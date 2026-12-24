package io.openmoney.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.core.money.CalculatorEngine
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.data.backup.CsvManager
import io.openmoney.app.data.backup.PdfReportGenerator
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.BudgetEntity
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.SeedData
import io.openmoney.app.data.local.SplitItemEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.FinanceRepository
import io.openmoney.app.data.repository.LedgerRepository
import io.openmoney.app.data.worker.RecurringTransactionWorker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BugFixRegressionTest {

    private lateinit var context: Context
    private lateinit var db: OpenMoneyDatabase
    private lateinit var ledger: LedgerRepository
    private lateinit var finance: FinanceRepository
    private lateinit var csvManager: CsvManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, OpenMoneyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        ledger = LedgerRepository(db)
        finance = FinanceRepository(db, ledger)
        csvManager = CsvManager(db, ledger)
    }

    @After
    fun teardown() {
        db.close()
    }

    // --- MoneyMath, Calculator, PeriodCalculator, SeedData ---

    @Test
    fun moneyMathHandlesOverflowCommaDecimalsFullCryptoDecimalsAndMissingRates() {
        // Bug #8: overflow returns null instead of wrapping
        assertNull(MoneyMath.toMinorUnitsOrNull(BigDecimal("99999999999999999999"), 2))
        assertNull(MoneyMath.parseToMinorUnits("999999999999999999999999", 2))
        assertEquals(12345L, MoneyMath.toMinorUnitsOrNull(BigDecimal("123.45"), 2))

        // Bug #9: European comma decimal vs US thousands
        assertEquals(12_50L, MoneyMath.parseToMinorUnits("12,50", 2))
        assertEquals(1234_50L, MoneyMath.parseToMinorUnits("1.234,50", 2))
        assertEquals(1234_50L, MoneyMath.parseToMinorUnits("1,234.50", 2))
        assertEquals(1_000_000L, MoneyMath.parseToMinorUnits("1,000,000", 0))

        // Bug #24: BTC 8-decimal precision is preserved in format()
        val btc = CurrencyCatalog.find("BTC")
        val formattedBtc = MoneyMath.format(12345678L, btc, locale = Locale.US)
        assertTrue("Expected 0.12345678 in $formattedBtc", formattedBtc.contains("0.12345678"))

        // Bug #3: missing FX rate returns null from resolveRateOrNull
        assertNull(MoneyMath.resolveRateOrNull("EUR", "SYP", emptyMap(), "USD"))
        assertEquals(BigDecimal.ONE, MoneyMath.resolveRateOrNull("USD", "USD", emptyMap(), "USD"))
    }

    @Test
    fun calculatorPercentAndDivideByZeroWorkProperly() {
        // Bug #29: contextual % and explicit divide-by-zero detection
        assertEquals("200+20", CalculatorEngine.applyPercent("200+10", 2))
        assertEquals("200-20", CalculatorEngine.applyPercent("200-10", 2))
        assertEquals("200×0.1", CalculatorEngine.applyPercent("200×10", 2))
        assertEquals("0.2", CalculatorEngine.applyPercent("20", 2))
        assertNull(CalculatorEngine.evaluateToDisplayOrNull("100÷0", 2))
        assertEquals("50", CalculatorEngine.evaluateToDisplayOrNull("100÷2", 2))
    }

    @Test
    fun periodCalculatorBiweekAllLocaleAndDatePickerTimezoneConversion() {
        // Bug #22: non-overlapping 14-day biweek cycles
        val d1 = LocalDate.of(2026, 3, 10)
        val p1 = PeriodCalculator.currentPeriod(PeriodType.BIWEEK, d1)
        val pNext = PeriodCalculator.shift(p1, 1L)
        val pPrev = PeriodCalculator.shift(p1, -1L)
        assertEquals(p1.endDate.plusDays(1), pNext.startDate)
        assertEquals(pPrev.endDate.plusDays(1), p1.startDate)
        assertEquals(13L, java.time.temporal.ChronoUnit.DAYS.between(p1.startDate, p1.endDate))

        // Bug #33: Arabic ALL label
        val allPeriod = PeriodCalculator.currentPeriod(PeriodType.ALL, d1)
        assertEquals("كل الوقت", allPeriod.formatLabel(Locale("ar")))
        assertEquals("All Time", allPeriod.formatLabel(Locale.ENGLISH))

        // Bug #17: DatePicker UTC midnight <-> local millis preserves calendar day in western timezones
        val westernZone = ZoneId.of("America/New_York")
        val targetDate = LocalDate.of(2026, 7, 15)
        val utcMidnight = targetDate.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val localMillis = PeriodCalculator.utcDateMillisToLocalMillis(utcMidnight, zoneId = westernZone)
        val roundTripDate = Instant.ofEpochMilli(localMillis).atZone(westernZone).toLocalDate()
        assertEquals(targetDate, roundTripDate)
        assertEquals(utcMidnight, PeriodCalculator.localMillisToUtcMidnightMillis(localMillis, zoneId = westernZone))
    }

    @Test
    fun seedDataScalesEmergencyGoalByCurrencyDecimals() = runTest {
        // Bug #14: SYP (0-dec) gets 1,000,000 SYP, not 100,000 SYP; KWD (3-dec) gets 1,000.000 KWD
        SeedData.populateDefaults(db, "SYP", isArabic = false)
        val sypSavings = db.accountDao().getAllAccounts().first { it.name == "Emergency Savings" }
        assertEquals(1_000_000L, sypSavings.targetAmountMinor)

        db.clearAllTables()
        SeedData.populateDefaults(db, "KWD", isArabic = false)
        val kwdSavings = db.accountDao().getAllAccounts().first { it.name == "Emergency Savings" }
        assertEquals(1_000_000L, kwdSavings.targetAmountMinor) // 1,000.000 KWD = 1,000 * 10^3
    }

    // --- LedgerRepository & FinanceRepository ---

    @Test
    fun crossCurrencyDebtConvertsUsingRateAndRejectsMissingRate() = runTest {
        // Bug #1: cross-currency debt conversion & rejection when FX rate is absent
        val eurAccId = ledger.saveAccount(AccountEntity(name = "Euro Bank", currencyCode = "EUR", initialBalanceMinor = 500_00L))
        val personId = ledger.savePerson(PersonEntity(name = "Omar", currencyCode = "USD"))

        // Without USD->EUR rate, moving money should throw IllegalArgumentException
        var threw = false
        try {
            ledger.recordPersonEntry(
                personId = personId,
                direction = DebtDirection.THEY_OWE,
                amountMinor = 100_00L,
                currencyCode = "USD",
                note = "Loan",
                moveMoney = true,
                accountId = eurAccId
            )
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected cross-currency debt without rate to fail cleanly", threw)
        assertEquals(500_00L, db.accountDao().getById(eurAccId)!!.currentBalanceMinor)

        // Add USD -> EUR = 0.90 rate -> lending $100 USD withdraws €90 EUR from Euro Bank!
        finance.saveExchangeRate("USD", "EUR", BigDecimal("0.90"))
        val entryId = ledger.recordPersonEntry(
            personId = personId,
            direction = DebtDirection.THEY_OWE,
            amountMinor = 100_00L,
            currencyCode = "USD",
            note = "Loan",
            moveMoney = true,
            accountId = eurAccId
        )
        assertEquals(410_00L, db.accountDao().getById(eurAccId)!!.currentBalanceMinor)
        val entry = db.personDao().getEntryById(entryId)!!
        val linkedTx = db.transactionDao().getById(entry.transactionId!!)!!
        assertEquals("EUR", linkedTx.currencyCode)
        assertEquals(90_00L, linkedTx.amountMinor)

        // Bug #2: deleting linked transaction also deletes the paired PersonEntryEntity
        ledger.deleteTransaction(linkedTx.id)
        assertNull(db.personDao().getEntryById(entryId))
        assertEquals(500_00L, db.accountDao().getById(eurAccId)!!.currentBalanceMinor)
    }

    @Test
    fun accountCurrencyIsLockedAfterTransactionsAndDeleteAccountCascadesCleanly() = runTest {
        // Bug #6: account currency cannot change once transactions exist
        val accA = ledger.saveAccount(AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 300_00L))
        val accB = ledger.saveAccount(AccountEntity(name = "Bank", currencyCode = "USD", initialBalanceMinor = 500_00L))
        ledger.saveTransaction(
            TransactionEntity(
                type = TransactionType.TRANSFER,
                accountId = accA,
                toAccountId = accB,
                amountMinor = 100_00L,
                toAmountMinor = 100_00L,
                currencyCode = "USD",
                toCurrencyCode = "USD"
            )
        )
        val loadedA = db.accountDao().getById(accA)!!
        ledger.saveAccount(loadedA.copy(currencyCode = "EUR"))
        assertEquals("USD", db.accountDao().getById(accA)!!.currencyCode)

        // Bug #5: deleting accA reverses transfer effect on accB and removes orphan transactions
        assertEquals(600_00L, db.accountDao().getById(accB)!!.currentBalanceMinor)
        ledger.deleteAccount(accA)
        assertNull(db.accountDao().getById(accA))
        assertEquals(500_00L, db.accountDao().getById(accB)!!.currentBalanceMinor)
        assertEquals(0, db.transactionDao().getAllTransactions().size)
    }

    @Test
    fun categoryDeleteCascadesAndUncategorizedAppearsInDonutBreakdown() = runTest {
        // Bug #7: deleting category cascades subcategories/budgets, clears tx refs, and Donut includes Uncategorized
        val accId = ledger.saveAccount(AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val parentCatId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        val subCatId = finance.saveCategory(CategoryEntity(name = "Snacks", kind = CategoryKind.EXPENSE, parentId = parentCatId))
        finance.saveBudget(BudgetEntity(name = "Food Budget", categoryId = parentCatId, limitMinor = 100_00L, currencyCode = "USD"))

        val txId = ledger.saveTransaction(
            TransactionEntity(
                type = TransactionType.EXPENSE,
                accountId = accId,
                categoryId = parentCatId,
                subcategoryId = subCatId,
                amountMinor = 35_00L,
                currencyCode = "USD"
            )
        )

        finance.deleteCategory(db.categoryDao().getById(parentCatId)!!)
        assertNull(db.categoryDao().getById(parentCatId))
        assertNull(db.categoryDao().getById(subCatId))
        assertTrue(db.budgetDao().getAllBudgets().isEmpty())
        val updatedTx = db.transactionDao().getById(txId)!!
        assertNull(updatedTx.categoryId)
        assertNull(updatedTx.subcategoryId)

        val period = PeriodCalculator.currentPeriod(PeriodType.MONTH)
        val txs = finance.observeAllTransactionsWithDetails().first()
        val cats = finance.observeAllCategories().first()
        val breakdown = finance.computeCategoryBreakdown(txs, cats, CategoryKind.EXPENSE, period, "USD", emptyMap(), emptyList())
        assertEquals(1, breakdown.size)
        assertEquals("Uncategorized", breakdown.single().category.name)
        assertEquals(35_00L, breakdown.single().amountBaseMinor)
    }

    @Test
    fun missingFxRatesAreSkippedAndFlaggedInsteadOf1To1() = runTest {
        // Bug #3: missing FX rate does not add 1,000,000 SYP as $1,000,000 USD
        val usdAcc = ledger.saveAccount(AccountEntity(name = "USD Cash", currencyCode = "USD", initialBalanceMinor = 100_00L))
        val sypAcc = ledger.saveAccount(AccountEntity(name = "SYP Cash", currencyCode = "SYP", initialBalanceMinor = 1_000_000L))
        assertTrue(usdAcc > 0L && sypAcc > 0L)

        val accounts = finance.observeAllAccounts().first()
        val netWorth = finance.computeTotalNetWorthBaseMinor(accounts, "USD", emptyMap(), emptyList())
        assertEquals(100_00L, netWorth)

        val missing = finance.computeMissingRateCurrencies(accounts, emptyList(), "USD", emptyMap())
        assertEquals(setOf("SYP"), missing)
    }

    @Test
    fun budgetDeduplicatesOverallNoPhantomRolloverAnd100PercentIsExceeded() = runTest {
        // Bug #16: saving a second overall budget updates existing instead of duplicating
        val id1 = finance.saveBudget(BudgetEntity(name = "Monthly", categoryId = null, limitMinor = 500_00L, currencyCode = "USD"))
        val id2 = finance.saveBudget(BudgetEntity(name = "Updated Monthly", categoryId = null, limitMinor = 600_00L, currencyCode = "USD"))
        assertEquals(id1, id2)
        assertEquals(1, db.budgetDao().getAllBudgets().size)

        // Bug #15: brand-new rollover budget has 0 rollover (no phantom +100% boost) & exact 100% isExceeded = true
        val accId = ledger.saveAccount(AccountEntity(name = "Main", currencyCode = "USD", initialBalanceMinor = 1000_00L))
        val today = LocalDate.of(2026, 8, 15)
        val month = PeriodCalculator.currentPeriod(PeriodType.MONTH, today)
        ledger.saveTransaction(
            TransactionEntity(
                type = TransactionType.EXPENSE,
                accountId = accId,
                amountMinor = 600_00L,
                currencyCode = "USD",
                timestamp = month.startEpochMillis() + 3_600_000L
            )
        )
        val b = db.budgetDao().getAllBudgets().single()
        finance.saveBudget(b.copy(rolloverEnabled = true, createdAt = month.startEpochMillis() + 1_000L))

        val progress = finance.computeBudgetProgressList(
            budgets = finance.observeActiveBudgets().first(),
            transactions = finance.observeAllTransactionsWithDetails().first(),
            categories = emptyList(),
            rates = emptyMap(),
            customCurrencies = emptyList(),
            baseCurrency = "USD",
            monthStartDay = 1,
            today = today
        ).single()

        assertEquals(0L, progress.rolloverDeltaMinor)
        assertEquals(600_00L, progress.effectiveLimitMinor)
        assertTrue(progress.isExceeded)
        assertFalse(progress.isWarning)
    }

    @Test
    fun recurringTransferPreservesDestinationCurrencyAndAnchorsJan31() = runTest {
        // Bug #23: Jan 31 -> Feb 28 -> Mar 31
        val zone = ZoneId.systemDefault()
        val jan31 = LocalDate.of(2026, 1, 31).atStartOfDay(zone).toInstant().toEpochMilli()
        val febNext = finance.computeNextDueMillis(jan31, RecurrenceFrequency.MONTHLY, 1, anchorDayOfMonth = 31)
        val marNext = finance.computeNextDueMillis(febNext, RecurrenceFrequency.MONTHLY, 1, anchorDayOfMonth = 31)
        assertEquals(LocalDate.of(2026, 2, 28), Instant.ofEpochMilli(febNext).atZone(zone).toLocalDate())
        assertEquals(LocalDate.of(2026, 3, 31), Instant.ofEpochMilli(marNext).atZone(zone).toLocalDate())

        // Bug #19: recurring cross-currency transfer sets toCurrencyCode & exchangeRate
        val usdAcc = ledger.saveAccount(AccountEntity(name = "USD", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val eurAcc = ledger.saveAccount(AccountEntity(name = "EUR", currencyCode = "EUR", initialBalanceMinor = 0L))
        val pastDue = System.currentTimeMillis() - 60_000L
        finance.saveRecurringRule(
            RecurringRuleEntity(
                title = "Monthly Savings FX",
                type = TransactionType.TRANSFER,
                accountId = usdAcc,
                toAccountId = eurAcc,
                amountMinor = 100_00L,
                toAmountMinor = 92_00L,
                currencyCode = "USD",
                frequency = RecurrenceFrequency.MONTHLY,
                nextDueMillis = pastDue,
                autoPost = true
            )
        )
        val res = finance.processDueRecurringRules(System.currentTimeMillis())
        assertEquals(1, res.autoPostedCount)
        val tx = db.transactionDao().getAllTransactions().single()
        assertEquals("EUR", tx.toCurrencyCode)
        assertEquals("0.92", tx.exchangeRate)
        assertEquals(400_00L, db.accountDao().getById(usdAcc)!!.currentBalanceMinor)
        assertEquals(92_00L, db.accountDao().getById(eurAcc)!!.currentBalanceMinor)
    }

    @Test
    fun creditCardDueDayHandlesMonthEndWraparound() {
        // Bug #20: Dec 31 -> dueDay 1 is 1 day away, not -30
        assertEquals(1, RecurringTransactionWorker.daysUntilDueDay(LocalDate.of(2026, 12, 31), 1))
        assertEquals(0, RecurringTransactionWorker.daysUntilDueDay(LocalDate.of(2026, 12, 31), 31))
        assertEquals(2, RecurringTransactionWorker.daysUntilDueDay(LocalDate.of(2026, 2, 27), 1))
    }

    // --- CSV & PDF ---

    @Test
    fun csvExportsSplitsAndImportsArabicCrossCurrencyAndDatetimeRows() = runTest {
        // Bug #12: split transaction export preserves category lines
        val cashId = ledger.saveAccount(AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 200_00L))
        val foodId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        val shopId = finance.saveCategory(CategoryEntity(name = "Shopping", kind = CategoryKind.EXPENSE))
        ledger.saveTransaction(
            tx = TransactionEntity(type = TransactionType.EXPENSE, accountId = cashId, amountMinor = 50_00L, currencyCode = "USD", isSplit = true),
            splitItems = listOf(
                SplitItemEntity(transactionId = 0L, categoryId = foodId, amountMinor = 30_00L, note = "Lunch"),
                SplitItemEntity(transactionId = 0L, categoryId = shopId, amountMinor = 20_00L, note = "Soap")
            )
        )
        val exported = csvManager.exportOpenMoneyCsv()
        assertTrue(exported.contains(",Food,,30,USD"))
        assertTrue(exported.contains(",Shopping,,20,USD"))

        // Bug #11 & #13: Arabic 1Money auto-detection, cross-currency account isolation, reversed Income, full datetime
        db.clearAllTables()
        val arabicCsv = """
            التاريخ,النوع,من حساب,إلى حساب,المبلغ,العملة,المبلغ 2,العملة 2,الوسوم,ملاحظات
            2026-10-05 14:30:00,مصروف,محفظة,طعام,15.50,USD,15.50,USD,,غداء
            2026-10-06 09:15:00,مصروف,محفظة,طعام,20000,SYP,20000,SYP,,فطور
            2026-10-07 08:00:00,دخل,راتب,محفظة,1000.00,USD,1000.00,USD,,راتب الشهر
        """.trimIndent()

        val result = csvManager.importCsvAutoDetect(arabicCsv, defaultCurrency = "USD")
        assertEquals(3, result.rowsImported)
        assertEquals(0, result.rowsSkipped)

        val usdWallet = db.accountDao().findByNameAndCurrency("محفظة", "USD")
        val sypWallet = db.accountDao().findByNameAndCurrency("محفظة (SYP)", "SYP")
        assertNotNull(usdWallet)
        assertNotNull(sypWallet)
        // USD wallet: -15.50 + 1000.00 = 984.50
        assertEquals(984_50L, usdWallet!!.currentBalanceMinor)
        // SYP wallet: -20,000 SYP
        assertEquals(-20_000L, sypWallet!!.currentBalanceMinor)

        // Verify full datetime preserved hour 14:30 on first tx
        val lunchTx = db.transactionDao().getAllTransactions().first { it.note == "غداء" }
        val lunchHour = Instant.ofEpochMilli(lunchTx.timestamp).atZone(ZoneId.systemDefault()).hour
        assertEquals(14, lunchHour)
    }

    @Test
    fun pdfGeneratorPaginatesLongReportsAndNormalizesCurrencySymbols() = runTest {
        // Bug #30: >48 lines produces multi-page PDF (/Count > 1) and normalizes non-ASCII currency symbols
        val sypAcc = ledger.saveAccount(AccountEntity(name = "SYP Cash", currencyCode = "SYP", initialBalanceMinor = 5_000_000L))
        val foodId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        repeat(60) { idx ->
            ledger.saveTransaction(
                TransactionEntity(
                    type = TransactionType.EXPENSE,
                    accountId = sypAcc,
                    categoryId = foodId,
                    amountMinor = 10_000L,
                    currencyCode = "SYP",
                    note = "Order #$idx"
                )
            )
        }
        val out = ByteArrayOutputStream()
        val period = PeriodCalculator.currentPeriod(PeriodType.MONTH)
        val txs = finance.observeAllTransactionsWithDetails().first()
        val cats = finance.observeAllCategories().first()
        val accounts = finance.observeAllAccounts().first()
        val breakdown = finance.computeCategoryBreakdown(txs, cats, CategoryKind.EXPENSE, period, "SYP", emptyMap(), emptyList())

        PdfReportGenerator.generateReport(
            output = out,
            period = period,
            baseCurrency = CurrencyCatalog.find("SYP"),
            customCurrencies = emptyList(),
            netWorthBaseMinor = 4_400_000L,
            totalIncomeMinor = 0L,
            totalExpenseMinor = 600_000L,
            accounts = accounts,
            expenseBreakdown = breakdown,
            transactions = txs
        )

        val pdfText = String(out.toByteArray(), Charsets.ISO_8859_1)
        assertTrue(pdfText.startsWith("%PDF-1.4"))
        assertTrue("Expected multi-page PDF (/Count 2), got:\n${pdfText.take(400)}", pdfText.contains("/Count 2"))
        assertTrue("Expected SYP transliteration instead of garbled Arabic symbol", pdfText.contains("SYP"))
    }
}
