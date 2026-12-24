package io.openmoney.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.data.backup.BackupManager
import io.openmoney.app.data.backup.CsvManager
import io.openmoney.app.data.backup.PdfReportGenerator
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.OpenMoneyDatabase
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
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BackupCsvPdfRobolectricTest {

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
    fun encryptedBackupRestoreRoundTripPreservesFullLedger() = runTest {
        val accId = ledger.saveAccount(AccountEntity(name = "Wallet", currencyCode = "USD", initialBalanceMinor = 200_00L))
        val catId = finance.saveCategory(CategoryEntity(name = "Coffee", kind = CategoryKind.EXPENSE))
        val tagId = finance.createOrGetTag("daily")
        ledger.saveTransaction(
            tx = TransactionEntity(type = TransactionType.EXPENSE, accountId = accId, categoryId = catId, amountMinor = 5_50L, currencyCode = "USD", note = "Latte"),
            tagIds = listOf(tagId)
        )

        val encrypted = backupManager.exportEncryptedBytes("MyPass123!")

        // Wipe database completely
        db.clearAllTables()
        assertEquals(0, db.accountDao().getAllAccounts().size)

        val summary = backupManager.restoreFromEncryptedBytes(encrypted, "MyPass123!")
        assertEquals(1, summary.accountsRestored)
        assertEquals(1, summary.transactionsRestored)
        assertEquals(194_50L, db.accountDao().getById(accId)!!.currentBalanceMinor)
        assertEquals(1, db.transactionDao().getTagIdsForTransaction(1L).size)
    }

    @Test
    fun importsReal1MoneyCsvWithSubcategoriesCrossCurrencyTransfersAndTags() = runTest {
        val sample1MoneyCsv = """
            DATE,TYPE,FROM ACCOUNT,TO ACCOUNT,AMOUNT,CURRENCY,AMOUNT 2,CURRENCY 2,TAGS,NOTES
            2026-10-01,Income,Bank,Salary,2000.00,USD,2000.00,USD,work,"October, salary"
            2026-10-02,Expense,Bank,Food (Groceries),45.50,USD,45.50,USD,home,Weekly veggies
            2026-10-03,Transfer,Bank,Syrian Cash,100.00,USD,1300000,SYP,exchange,Changed at market
        """.trimIndent()

        val result = csvManager.import1MoneyCsv(sample1MoneyCsv, defaultCurrency = "USD")
        assertEquals(3, result.rowsImported)
        assertEquals(0, result.rowsSkipped)
        assertEquals(2, result.accountsCreated) // Bank + Syrian Cash

        val bank = db.accountDao().findByName("Bank")!!
        val sypCash = db.accountDao().findByName("Syrian Cash")!!
        // Bank: +2000 - 45.50 - 100 = 1854.50
        assertEquals(1854_50L, bank.currentBalanceMinor)
        // Syrian Cash: +1,300,000 SYP (0 decimals)
        assertEquals(1_300_000L, sypCash.currentBalanceMinor)

        // Subcategory "Groceries" under "Food" was created!
        val foodCat = db.categoryDao().findTopLevelByName("Food", CategoryKind.EXPENSE)!!
        val groceriesSub = db.categoryDao().findSubcategoryByName("Groceries", foodCat.id)
        assertTrue(groceriesSub != null)

        // Export OpenMoney CSV and verify it contains the quoted note
        val exportedCsv = csvManager.exportOpenMoneyCsv()
        assertTrue(exportedCsv.contains("\"October, salary\""))
        assertTrue(exportedCsv.contains("Groceries"))
    }

    @Test
    fun offlinePdfReportGeneratorWritesValidPdfHeader() = runTest {
        val accId = ledger.saveAccount(AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val catId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        ledger.saveTransaction(
            TransactionEntity(type = TransactionType.EXPENSE, accountId = accId, categoryId = catId, amountMinor = 25_00L, currencyCode = "USD", note = "Dinner")
        )

        val out = ByteArrayOutputStream()
        val period = PeriodCalculator.currentPeriod(PeriodType.MONTH)
        val txs = finance.observeAllTransactionsWithDetails().first()
        val cats = finance.observeAllCategories().first()
        val accounts = finance.observeAllAccounts().first()
        val breakdown = finance.computeCategoryBreakdown(txs, cats, CategoryKind.EXPENSE, period, "USD", emptyMap(), emptyList())

        PdfReportGenerator.generateReport(
            output = out,
            period = period,
            baseCurrency = CurrencyCatalog.find("USD"),
            customCurrencies = emptyList(),
            netWorthBaseMinor = 475_00L,
            totalIncomeMinor = 0L,
            totalExpenseMinor = 25_00L,
            accounts = accounts,
            expenseBreakdown = breakdown,
            transactions = txs
        )

        val bytes = out.toByteArray()
        assertTrue("PDF should be non-empty", bytes.size > 100)
        val header = String(bytes.copyOfRange(0, 5), Charsets.US_ASCII)
        assertEquals("%PDF-", header)
    }

    @Test
    fun seedDataPopulatesLocalizedArabicDefaults() = runTest {
        val defAccId = io.openmoney.app.data.local.SeedData.populateDefaults(db, "SYP", isArabic = true)
        assertTrue(defAccId > 0L)
        val accounts = db.accountDao().getAllAccounts()
        val categories = db.categoryDao().getAllCategories()
        assertEquals(3, accounts.size)
        assertTrue(accounts.any { it.name == "نقدي" && it.currencyCode == "SYP" })
        assertTrue(categories.any { it.name == "طعام وبقالة" && it.parentId == null })
        assertTrue(categories.any { it.name == "بقالة" && it.parentId != null })
    }
}
