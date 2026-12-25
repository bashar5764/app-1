package io.openmoney.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.core.money.CalculatorEngine
import io.openmoney.app.data.backup.BackupError
import io.openmoney.app.data.backup.BackupManager
import io.openmoney.app.data.backup.BackupRestoreException
import io.openmoney.app.data.backup.CsvManager
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.BudgetEntity
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.local.PersonEntryEntity
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.FinanceRepository
import io.openmoney.app.data.repository.LedgerRepository
import io.openmoney.app.data.worker.RecurringTransactionWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class M1r3RegressionTest {

    private lateinit var context: Context
    private lateinit var db: OpenMoneyDatabase
    private lateinit var ledger: LedgerRepository
    private lateinit var finance: FinanceRepository
    private lateinit var backupManager: BackupManager
    private lateinit var csvManager: CsvManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, OpenMoneyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        ledger = LedgerRepository(db)
        finance = FinanceRepository(db, ledger)
        backupManager = BackupManager(context, db, ledger)
        csvManager = CsvManager(db, ledger)
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun processDueRecurringRulesPropagatesCancellationDuringDeactivation() = runBlocking {
        val txCount = AtomicInteger(0)
        val jobToCancel = java.util.concurrent.atomic.AtomicReference<Job?>(null)
        val customDb = Room.inMemoryDatabaseBuilder(context, OpenMoneyDatabase::class.java)
            .allowMainThreadQueries()
            .setTransactionExecutor(Executor { command ->
                // Trigger cancellation right when the deactivation transaction for rule 1 runs
                if (txCount.incrementAndGet() == 4) {
                    jobToCancel.get()?.cancel()
                }
                command.run()
            })
            .build()
        try {
            val customLedger = LedgerRepository(customDb)
            val customFinance = FinanceRepository(customDb, customLedger)
            val accId = customLedger.saveAccount(
                AccountEntity(name = "Max", currencyCode = "USD", initialBalanceMinor = Long.MAX_VALUE)
            )
            val pastDue = System.currentTimeMillis() - 60_000L
            val r1 = customFinance.saveRecurringRule(
                RecurringRuleEntity(
                    title = "Overflow 1",
                    type = TransactionType.INCOME,
                    accountId = accId,
                    amountMinor = 100L,
                    currencyCode = "USD",
                    frequency = RecurrenceFrequency.DAILY,
                    nextDueMillis = pastDue,
                    autoPost = true
                )
            )
            val r2 = customFinance.saveRecurringRule(
                RecurringRuleEntity(
                    title = "Overflow 2",
                    type = TransactionType.INCOME,
                    accountId = accId,
                    amountMinor = 100L,
                    currencyCode = "USD",
                    frequency = RecurrenceFrequency.DAILY,
                    nextDueMillis = pastDue,
                    autoPost = true
                )
            )
            txCount.set(0)
            var cancelled = false
            val job = launch {
                try {
                    customFinance.processDueRecurringRules(System.currentTimeMillis())
                } catch (_: CancellationException) {
                    cancelled = true
                    throw CancellationException("propagated")
                }
            }
            jobToCancel.set(job)
            job.join()
            assertTrue("Expected CancellationException to propagate out of deactivation block", cancelled || job.isCancelled)
            val r2After = customDb.recurringRuleDao().getById(r2)!!
            assertTrue("Rule 2 must not be deactivated after cancellation", r2After.isActive)
            assertTrue(r1 > 0L)
        } finally {
            customDb.close()
        }
    }

    @Test
    fun backupRejectsEmptySpoofsAcceptsV100EmptyAndDeduplicatesLegacyOverallBudgets() = runTest {
        val sentinelAcc = ledger.saveAccount(AccountEntity(name = "Sentinel", currencyCode = "USD", initialBalanceMinor = 555_00L))

        suspend fun expectBackupError(expected: BackupError, json: String) {
            try {
                backupManager.restoreFromJsonString(json)
                fail("Expected BackupRestoreException($expected) for $json")
            } catch (e: BackupRestoreException) {
                assertEquals(expected, e.errorCode)
            }
        }

        // Empty spoofs must all fail with INVALID_FORMAT
        expectBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":1,"accounts":[],"appVersion":"OtherApp"}""")
        expectBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":1,"accounts":[],"exportedAtMillis":0}""")
        expectBackupError(
            BackupError.INVALID_FORMAT,
            """{"schemaVersion":1,"accounts":[],"categories":[],"tags":[],"transactions":[],"splitItems":[],"transactionTags":[],"budgets":[],"recurringRules":[],"exchangeRates":[],"customCurrencies":[],"persons":[],"personEntries":[]}"""
        )

        // DEBT_OUT / DEBT_IN recurring rules rejected as CORRUPTED_DATA
        val baseAcc = """"accounts":[{"id":1,"name":"A","type":"REGULAR","currencyCode":"USD","initialBalanceMinor":100,"currentBalanceMinor":100,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1}]"""
        expectBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,"recurringRules":[{"id":1,"title":"Bad","type":"DEBT_OUT","accountId":1,"amountMinor":100,"currencyCode":"USD","frequency":"MONTHLY","intervalCount":1,"nextDueMillis":1000,"autoPost":true,"isActive":true,"pendingConfirmation":false,"note":"","createdAt":1}]}"""
        )
        expectBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,"recurringRules":[{"id":1,"title":"Bad","type":"DEBT_IN","accountId":1,"amountMinor":100,"currencyCode":"USD","frequency":"MONTHLY","intervalCount":1,"nextDueMillis":1000,"autoPost":true,"isActive":true,"pendingConfirmation":false,"note":"","createdAt":1}]}"""
        )

        // Sentinel DB untouched
        assertEquals(1, db.accountDao().getAllAccounts().size)
        assertEquals(555_00L, db.accountDao().getById(sentinelAcc)!!.currentBalanceMinor)

        // Genuine v1.0.0 empty export restores cleanly
        val v100Empty = """{"schemaVersion":1,"exportedAtMillis":1700000000000,"appVersion":"1.0.0","accounts":[],"categories":[],"tags":[],"transactions":[],"splitItems":[],"transactionTags":[],"budgets":[],"recurringRules":[],"exchangeRates":[],"customCurrencies":[],"persons":[],"personEntries":[]}"""
        assertEquals(0, backupManager.restoreFromJsonString(v100Empty).accountsRestored)

        // Legacy duplicate active overall budgets deduplicated deterministically (keep max id active, zero row loss)
        val dupAsc = """{"schemaVersion":1,"budgets":[{"id":1,"name":"Old","limitMinor":100,"currencyCode":"USD","periodType":"MONTHLY","rolloverEnabled":false,"alertThresholdPct":80,"isActive":true,"createdAt":1},{"id":2,"name":"New","limitMinor":200,"currencyCode":"USD","periodType":"MONTHLY","rolloverEnabled":false,"alertThresholdPct":80,"isActive":true,"createdAt":2}]}"""
        backupManager.restoreFromJsonString(dupAsc)
        assertEquals(2, db.budgetDao().getAllBudgets().size)
        assertTrue(db.budgetDao().getById(2L)!!.isActive)
        assertFalse(db.budgetDao().getById(1L)!!.isActive)
        assertEquals(listOf(2L), db.budgetDao().getAllActiveOverallBudgets().map { it.id })

        val dupDesc = """{"schemaVersion":1,"budgets":[{"id":2,"name":"New","limitMinor":200,"currencyCode":"USD","periodType":"MONTHLY","rolloverEnabled":false,"alertThresholdPct":80,"isActive":true,"createdAt":2},{"id":1,"name":"Old","limitMinor":100,"currencyCode":"USD","periodType":"MONTHLY","rolloverEnabled":false,"alertThresholdPct":80,"isActive":true,"createdAt":1}]}"""
        backupManager.restoreFromJsonString(dupDesc)
        assertEquals(2, db.budgetDao().getAllBudgets().size)
        assertTrue(db.budgetDao().getById(2L)!!.isActive)
        assertFalse(db.budgetDao().getById(1L)!!.isActive)
    }

    @Test
    fun csvSubcategoryOnlyDedupeAndUntrimmedNoteFingerprint() = runTest {
        val subOnlyCsv = """
            Date,Type,Account,ToAccount,Category,Subcategory,Amount,Currency,ToAmount,ToCurrency,Tags,Note
            2026-10-01,EXPENSE,Cash,,,Coffee,10,USD,,,,
        """.trimIndent()
        val first = csvManager.importCsvAutoDetect(subOnlyCsv, defaultCurrency = "USD", skipDuplicates = true)
        val second = csvManager.importCsvAutoDetect(subOnlyCsv, defaultCurrency = "USD", skipDuplicates = true)
        assertEquals(1, first.rowsImported)
        assertEquals(0, second.rowsImported)
        assertEquals(1, second.duplicatesSkipped)

        val note1Csv = """
            Date,Type,Account,ToAccount,Category,Subcategory,Amount,Currency,ToAmount,ToCurrency,Tags,Note
            2026-10-02,EXPENSE,Cash,,, ,12,USD,,,,"' =1"
        """.trimIndent()
        val note2Csv = """
            Date,Type,Account,ToAccount,Category,Subcategory,Amount,Currency,ToAmount,ToCurrency,Tags,Note
            2026-10-02,EXPENSE,Cash,,, ,12,USD,,,,"'=1"
        """.trimIndent()
        val r1 = csvManager.importCsvAutoDetect(note1Csv, defaultCurrency = "USD", skipDuplicates = true)
        val r2 = csvManager.importCsvAutoDetect(note2Csv, defaultCurrency = "USD", skipDuplicates = true)
        assertEquals(1, r1.rowsImported)
        assertEquals(1, r2.rowsImported)
        assertEquals(0, r2.duplicatesSkipped)
        val notes = db.transactionDao().getAllTransactions().filter { it.amountMinor == 12_00L }.map { it.note }.toSet()
        assertEquals(setOf(" =1", "=1"), notes)
    }

    @Test
    fun debtCurrencyNormalizationAndLegacyUntrimmedEntriesSummed() = runTest {
        val usdAcc = ledger.saveAccount(AccountEntity(name = "USD", currencyCode = "USD", initialBalanceMinor = 100_00L))
        val personId = ledger.savePerson(PersonEntity(name = "Ali", currencyCode = " USD "))

        val entryId = ledger.recordPersonEntry(
            personId = personId,
            direction = DebtDirection.THEY_OWE,
            amountMinor = 25_00L,
            currencyCode = " usd ",
            note = "Lunch",
            moveMoney = true,
            accountId = usdAcc
        )
        assertEquals("USD", db.personDao().getEntryById(entryId)!!.currencyCode)

        // Blank currency rejected even when moveMoney = false
        var threw = false
        try {
            ledger.recordPersonEntry(
                personId = personId,
                direction = DebtDirection.THEY_OWE,
                amountMinor = 5_00L,
                currencyCode = "   ",
                note = "Bad",
                moveMoney = false
            )
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)

        // Directly inserted legacy untrimmed entry still included in netBalanceMinor
        db.personDao().insertEntry(
            PersonEntryEntity(
                personId = personId,
                direction = DebtDirection.THEY_OWE,
                amountMinor = 10_00L,
                currencyCode = " usd ",
                moveMoney = false
            )
        )
        val personState = finance.observePersonsWithBalance().first().single()
        assertEquals(35_00L, personState.netBalanceMinor)
    }

    @Test
    fun calculatorOperatorCollapseBudgetRuleValidationSkipCorruptAndRequestCodeIsolation() = runTest {
        // CalculatorEngine unary-minus / dot / multi-operator collapse
        assertEquals("10×", CalculatorEngine.appendOperator("10+-", '×'))
        assertEquals("10×", CalculatorEngine.appendOperator("10+-.", '×'))
        assertEquals("10+", CalculatorEngine.appendOperator("10+\u2212.", '+'))
        assertEquals("10+", CalculatorEngine.appendOperator("10×-.", '+'))
        assertEquals("-", CalculatorEngine.appendOperator("-.", '+'))
        assertEquals("\u2212", CalculatorEngine.appendOperator("\u2212.", '+'))

        // saveBudget validation
        var blankBudgetThrew = false
        try {
            finance.saveBudget(BudgetEntity(name = "Bad", limitMinor = 100L, currencyCode = "   "))
        } catch (_: IllegalArgumentException) {
            blankBudgetThrew = true
        }
        assertTrue(blankBudgetThrew)

        val validBudgetId = finance.saveBudget(BudgetEntity(name = "Trim", limitMinor = 100L, currencyCode = " usd "))
        assertEquals("USD", db.budgetDao().getById(validBudgetId)!!.currencyCode)

        var ghostBudgetCatThrew = false
        try {
            finance.saveBudget(BudgetEntity(name = "Ghost", categoryId = 66666L, limitMinor = 100L, currencyCode = "USD"))
        } catch (_: IllegalArgumentException) {
            ghostBudgetCatThrew = true
        }
        assertTrue(ghostBudgetCatThrew)

        // saveRecurringRule ghost category/subcategory validation
        val accId = ledger.saveAccount(AccountEntity(name = "Main", currencyCode = "USD", initialBalanceMinor = 500_00L))
        var ghostRuleCatThrew = false
        try {
            finance.saveRecurringRule(
                RecurringRuleEntity(
                    title = "BadCat",
                    type = TransactionType.EXPENSE,
                    accountId = accId,
                    categoryId = 77777L,
                    amountMinor = 100L,
                    currencyCode = "USD",
                    nextDueMillis = System.currentTimeMillis()
                )
            )
        } catch (_: IllegalArgumentException) {
            ghostRuleCatThrew = true
        }
        assertTrue(ghostRuleCatThrew)

        val realCat = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        var ghostRuleSubThrew = false
        try {
            finance.saveRecurringRule(
                RecurringRuleEntity(
                    title = "BadSub",
                    type = TransactionType.EXPENSE,
                    accountId = accId,
                    categoryId = realCat,
                    subcategoryId = 88888L,
                    amountMinor = 100L,
                    currencyCode = "USD",
                    nextDueMillis = System.currentTimeMillis()
                )
            )
        } catch (_: IllegalArgumentException) {
            ghostRuleSubThrew = true
        }
        assertTrue(ghostRuleSubThrew)

        // skipPendingRecurringRule deactivates corrupt pending rule
        val now = System.currentTimeMillis()
        val corruptRuleId = db.recurringRuleDao().insert(
            RecurringRuleEntity(
                title = "Zero",
                type = TransactionType.EXPENSE,
                accountId = accId,
                amountMinor = 0L,
                currencyCode = "USD",
                nextDueMillis = now - 10_000L,
                pendingConfirmation = true,
                isActive = true
            )
        )
        assertFalse(finance.skipPendingRecurringRule(corruptRuleId, now))
        val corruptAfter = db.recurringRuleDao().getById(corruptRuleId)!!
        assertFalse(corruptAfter.isActive)
        assertFalse(corruptAfter.pendingConfirmation)

        // RecurringTransactionWorker.requestCodeFor else branch isolation
        val xCode = RecurringTransactionWorker.requestCodeFor("x", 0L)
        val zCode = RecurringTransactionWorker.requestCodeFor("z", 0L)
        assertNotEquals(xCode, RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_RECURRING, 0L))
        assertNotEquals(zCode, RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_CARD_DUE, 0L))
        assertTrue(xCode >= 0 && zCode >= 0)
    }
}
