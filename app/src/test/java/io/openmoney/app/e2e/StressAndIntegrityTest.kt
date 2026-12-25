package io.openmoney.app.e2e

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.OpenMoneyApp
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.data.backup.BackupManager
import io.openmoney.app.data.backup.CsvManager
import io.openmoney.app.data.backup.PdfLabels
import io.openmoney.app.data.backup.PdfReportGenerator
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.FinanceRepository
import io.openmoney.app.data.repository.LedgerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = OpenMoneyApp::class)
class StressAndIntegrityTest {

    private lateinit var db: OpenMoneyDatabase
    private lateinit var ledger: LedgerRepository
    private lateinit var finance: FinanceRepository
    private lateinit var backupManager: BackupManager
    private lateinit var csvManager: CsvManager

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        db = Room.inMemoryDatabaseBuilder(ctx, OpenMoneyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        ledger = LedgerRepository(db)
        finance = FinanceRepository(db, ledger)
        backupManager = BackupManager(ctx, db, ledger)
        csvManager = CsvManager(db, ledger)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun fiveThousandTransactionsJsonAndEncryptedBackupRoundTripExact() = runBlocking {
        val accId = ledger.saveAccount(
            AccountEntity(name = "Main USD", currencyCode = "USD", initialBalanceMinor = 10_000_000L)
        )
        val catId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        val baseTime = System.currentTimeMillis() - 6000L * 60_000L
        var expectedBalance = 10_000_000L

        val txBatch = (1..5_000).map { i ->
            val amt = (i % 97 + 1) * 100L
            expectedBalance -= amt
            TransactionEntity(
                type = TransactionType.EXPENSE,
                accountId = accId,
                categoryId = catId,
                amountMinor = amt,
                currencyCode = "USD",
                timestamp = baseTime + i * 60_000L,
                note = "Tx #$i"
            )
        }
        db.transactionDao().insertAll(txBatch)
        db.accountDao().setBalance(accId, expectedBalance)

        // JSON backup & restore
        val json = backupManager.exportJsonString()
        db.clearAllTables()
        val jsonSummary = backupManager.restoreFromJsonString(json)
        assertEquals(5_000, jsonSummary.transactionsRestored)
        assertEquals(expectedBalance, db.accountDao().getById(accId)!!.currentBalanceMinor)

        // AES-256-GCM encrypted backup & restore
        val encrypted = backupManager.exportEncryptedBytes("Str0ng-Test-Pass!")
        db.clearAllTables()
        val encSummary = backupManager.restoreFromEncryptedBytes(encrypted, "Str0ng-Test-Pass!")
        assertEquals(5_000, encSummary.transactionsRestored)
        assertEquals(expectedBalance, db.accountDao().getById(accId)!!.currentBalanceMinor)
        assertEquals(0, ledger.recalculateBalances().accountsFixed)
    }

    @Test
    fun twoThousandRowCsvFormulaInjectionRoundTripAndDeduplication() = runBlocking {
        val accId = ledger.saveAccount(
            AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 500_000_00L)
        )
        val catId = finance.saveCategory(CategoryEntity(name = "Misc", kind = CategoryKind.EXPENSE))
        val baseTime = LocalDate.of(2026, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val payloads = listOf("=SUM(A1:A2)", "+cmd|' /C calc'!A0", "-1+1", "@SUM(1+1)")

        val rows = (1..2_000).map { i ->
            TransactionEntity(
                type = TransactionType.EXPENSE,
                accountId = accId,
                categoryId = catId,
                amountMinor = 100L + (i % 50),
                currencyCode = "USD",
                timestamp = baseTime + i * 60_000L,
                note = payloads[i % payloads.size] + " #$i"
            )
        }
        db.transactionDao().insertAll(rows)
        ledger.recalculateBalances()

        val exportedCsv = csvManager.exportOpenMoneyCsv()
        assertTrue("Formula neutralization prefix missing in exported CSV", exportedCsv.contains("'=SUM(A1:A2)"))

        db.clearAllTables()
        val firstImport = csvManager.importCsvAutoDetect(exportedCsv, "USD")
        assertEquals(2_000, firstImport.rowsImported)
        assertEquals(0, firstImport.duplicatesSkipped)

        val importedNotes = finance.observeAllTransactionsWithDetails().first().map { it.transaction.note }.toSet()
        assertTrue("Bijective unescape must restore original formula note", importedNotes.any { it == "=SUM(A1:A2) #4" })

        // Re-importing the exact same CSV deduplicates all 2,000 rows
        val secondImport = csvManager.importCsvAutoDetect(exportedCsv, "USD")
        assertEquals(0, secondImport.rowsImported)
        assertEquals(2_000, secondImport.duplicatesSkipped)
    }

    @Test
    fun fiveHundredTransactionsPdfGenerationEnAndArValidHeaderAndEof() = runBlocking {
        val accId = ledger.saveAccount(AccountEntity(name = "Bank", currencyCode = "USD", initialBalanceMinor = 900_000L))
        val catId = finance.saveCategory(CategoryEntity(name = "Dining", kind = CategoryKind.EXPENSE))
        val baseTime = System.currentTimeMillis() - 600L * 60_000L
        db.transactionDao().insertAll(
            (1..500).map { i ->
                TransactionEntity(
                    type = TransactionType.EXPENSE,
                    accountId = accId,
                    categoryId = catId,
                    amountMinor = 250L,
                    currencyCode = "USD",
                    timestamp = baseTime + i * 60_000L,
                    note = if (i % 2 == 0) "Coffee $i" else "قهوة $i"
                )
            }
        )
        val details = finance.observeAllTransactionsWithDetails().first()
        val accounts = finance.observeAllAccounts().first()
        val usd = CurrencyCatalog.find("USD", emptyList())
        val period = PeriodCalculator.currentPeriod(PeriodType.ALL)

        for (locale in listOf(Locale.US, Locale.forLanguageTag("ar"))) {
            val out = ByteArrayOutputStream()
            PdfReportGenerator.generateReport(
                output = out,
                period = period,
                baseCurrency = usd,
                customCurrencies = emptyList(),
                netWorthBaseMinor = 775_000L,
                totalIncomeMinor = 0L,
                totalExpenseMinor = 125_000L,
                accounts = accounts,
                expenseBreakdown = emptyList(),
                transactions = details,
                labels = PdfLabels(),
                locale = locale
            )
            val pdfText = out.toByteArray().toString(Charsets.ISO_8859_1)
            assertTrue("Must start with %PDF-", pdfText.startsWith("%PDF-"))
            assertEquals("Must contain exactly one %PDF- header", 1, Regex("%PDF-").findAll(pdfText).count())
            assertTrue("Must contain %%EOF trailer", pdfText.contains("%%EOF"))
        }
    }

    @Test
    fun concurrentMultiCoroutineRecurringConfirmPostsExactlyOnce() = runBlocking {
        val accId = ledger.saveAccount(AccountEntity(name = "Main", currencyCode = "USD", initialBalanceMinor = 50_000L))
        val pastDue = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val ruleId = finance.saveRecurringRule(
            RecurringRuleEntity(
                title = "Internet",
                type = TransactionType.EXPENSE,
                accountId = accId,
                amountMinor = 5_000L,
                currencyCode = "USD",
                frequency = RecurrenceFrequency.MONTHLY,
                nextDueMillis = pastDue,
                autoPost = false,
                pendingConfirmation = true
            )
        )

        val results = (1..8).map {
            async(Dispatchers.Default) {
                finance.confirmPendingRecurringRule(ruleId)
            }
        }.awaitAll()

        assertEquals("Exactly one caller may confirm the pending rule", 1, results.count { it })
        assertEquals(45_000L, db.accountDao().getById(accId)!!.currentBalanceMinor)
        assertEquals(1, db.transactionDao().getAllTransactions().size)
    }
}
