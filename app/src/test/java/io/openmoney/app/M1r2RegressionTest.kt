package io.openmoney.app

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.core.money.CalculatorEngine
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.core.prefs.AppPreferences
import io.openmoney.app.core.prefs.UserPreferences
import io.openmoney.app.core.security.CryptoBackup
import io.openmoney.app.data.backup.BackupError
import io.openmoney.app.data.backup.BackupManager
import io.openmoney.app.data.backup.BackupRestoreException
import io.openmoney.app.data.backup.CsvImportError
import io.openmoney.app.data.backup.CsvManager
import io.openmoney.app.data.backup.PdfLabels
import io.openmoney.app.data.backup.PdfReportGenerator
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.AccountType
import io.openmoney.app.data.local.BudgetEntity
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
import io.openmoney.app.data.repository.ReceiptStorage
import io.openmoney.app.data.repository.TransactionWithDetails
import io.openmoney.app.data.worker.RecurringTransactionWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class M1r2RegressionTest {

    private lateinit var context: Context
    private lateinit var db: OpenMoneyDatabase
    private lateinit var receiptStorage: ReceiptStorage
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
        receiptStorage = ReceiptStorage(context)
        ledger = LedgerRepository(db, receiptStorage)
        finance = FinanceRepository(db, ledger)
        backupManager = BackupManager(context, db, ledger)
        csvManager = CsvManager(db, ledger)
    }

    @After
    fun teardown() {
        db.close()
        File(context.filesDir, "receipts").deleteRecursively()
        File(context.cacheDir, "m1r2_exports").deleteRecursively()
    }

    private suspend fun assertBackupError(expected: BackupError, json: String) {
        try {
            backupManager.restoreFromJsonString(json)
            fail("Expected BackupRestoreException($expected) for: $json")
        } catch (e: BackupRestoreException) {
            assertEquals("Wrong error code for $json: ${e.message}", expected, e.errorCode)
        }
    }

    // --- Backup & Crypto ---

    @Test
    fun backupRejectsNonIntegerSchemaEmptySpoofsInvalidPksCyclesTagsSplitsAndSemanticGaps() = runTest {
        val accId = ledger.saveAccount(AccountEntity(name = "Sentinel", currencyCode = "USD", initialBalanceMinor = 777_00L))

        // Strict schemaVersion checks & spoofed/empty JSON
        assertBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":1}""")
        assertBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":1,"foo":"bar"}""")
        assertBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":1,"app":"OtherApp","items":[1,2,3]}""")
        assertBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":1,"accounts":[]}""")
        assertBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":"1","accounts":[]}""")
        assertBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":" 1 ","accounts":[]}""")
        assertBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":1.0,"accounts":[]}""")
        assertBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":true,"accounts":[]}""")
        assertBackupError(BackupError.INVALID_FORMAT, """{"schemaVersion":null,"accounts":[]}""")
        assertBackupError(BackupError.UNSUPPORTED_VERSION, """{"schemaVersion":0,"accounts":[]}""")
        assertBackupError(BackupError.UNSUPPORTED_VERSION, """{"schemaVersion":2,"accounts":[]}""")

        // id <= 0L rejected
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"accounts":[{"id":0,"name":"A","type":"REGULAR","currencyCode":"USD","initialBalanceMinor":0,"currentBalanceMinor":0,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1}]}"""
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"accounts":[{"id":-5,"name":"A","type":"REGULAR","currencyCode":"USD","initialBalanceMinor":0,"currentBalanceMinor":0,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1}]}"""
        )
        // initialBalanceMinor == Long.MIN_VALUE rejected
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"accounts":[{"id":1,"name":"A","type":"REGULAR","currencyCode":"USD","initialBalanceMinor":-9223372036854775808,"currentBalanceMinor":0,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1}]}"""
        )

        // Category cycles (A->B->A, A->B->C->A) and cross-kind parent
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"categories":[{"id":1,"name":"A","kind":"EXPENSE","parentId":2,"iconKey":"c","colorHex":0,"isArchived":false,"sortOrder":0},{"id":2,"name":"B","kind":"EXPENSE","parentId":1,"iconKey":"c","colorHex":0,"isArchived":false,"sortOrder":0}]}"""
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"categories":[{"id":1,"name":"A","kind":"EXPENSE","parentId":2,"iconKey":"c","colorHex":0,"isArchived":false,"sortOrder":0},{"id":2,"name":"B","kind":"EXPENSE","parentId":3,"iconKey":"c","colorHex":0,"isArchived":false,"sortOrder":0},{"id":3,"name":"C","kind":"EXPENSE","parentId":1,"iconKey":"c","colorHex":0,"isArchived":false,"sortOrder":0}]}"""
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"categories":[{"id":1,"name":"Inc","kind":"INCOME","iconKey":"c","colorHex":0,"isArchived":false,"sortOrder":0},{"id":2,"name":"Exp","kind":"EXPENSE","parentId":1,"iconKey":"c","colorHex":0,"isArchived":false,"sortOrder":0}]}"""
        )

        // Tag duplicates across NFC/NFD and NBSP/space
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            "{\"schemaVersion\":1,\"tags\":[{\"id\":1,\"name\":\"caf\u00E9\",\"colorHex\":0},{\"id\":2,\"name\":\"cafe\u0301\",\"colorHex\":0}]}"
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            "{\"schemaVersion\":1,\"tags\":[{\"id\":1,\"name\":\"my\u00A0tag\",\"colorHex\":0},{\"id\":2,\"name\":\"my tag\",\"colorHex\":0}]}"
        )

        val baseAcc = """"accounts":[{"id":1,"name":"A","type":"REGULAR","currencyCode":"USD","initialBalanceMinor":0,"currentBalanceMinor":0,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1},{"id":2,"name":"B","type":"REGULAR","currencyCode":"USD","initialBalanceMinor":0,"currentBalanceMinor":0,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1}]"""
        val baseCat = """"categories":[{"id":1,"name":"Food","kind":"EXPENSE","iconKey":"c","colorHex":0,"isArchived":false,"sortOrder":0}]"""

        // Split mismatches, split on non-split, split on transfer, isSplit with 0 splits
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,$baseCat,"transactions":[{"id":1,"type":"EXPENSE","accountId":1,"amountMinor":1000,"currencyCode":"USD","timestamp":1,"note":"","isSplit":true,"createdAt":1,"updatedAt":1}],"splitItems":[{"id":1,"transactionId":1,"categoryId":1,"amountMinor":500,"note":""}]}"""
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,$baseCat,"transactions":[{"id":1,"type":"EXPENSE","accountId":1,"amountMinor":1000,"currencyCode":"USD","timestamp":1,"note":"","isSplit":false,"createdAt":1,"updatedAt":1}],"splitItems":[{"id":1,"transactionId":1,"categoryId":1,"amountMinor":1000,"note":""}]}"""
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,$baseCat,"transactions":[{"id":1,"type":"TRANSFER","accountId":1,"toAccountId":2,"amountMinor":1000,"toAmountMinor":1000,"currencyCode":"USD","toCurrencyCode":"USD","timestamp":1,"note":"","isSplit":true,"createdAt":1,"updatedAt":1}],"splitItems":[{"id":1,"transactionId":1,"categoryId":1,"amountMinor":1000,"note":""}]}"""
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,$baseCat,"transactions":[{"id":1,"type":"EXPENSE","accountId":1,"amountMinor":1000,"currencyCode":"USD","timestamp":1,"note":"","isSplit":true,"createdAt":1,"updatedAt":1}]}"""
        )

        // DEBT_* missing personId, person_entry linked to EXPENSE, duplicate person_entry.transactionId
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,"transactions":[{"id":1,"type":"DEBT_OUT","accountId":1,"amountMinor":100,"currencyCode":"USD","timestamp":1,"note":"","isSplit":false,"createdAt":1,"updatedAt":1}]}"""
        )
        val basePerson = """"persons":[{"id":1,"name":"Ali","contact":"","note":"","currencyCode":"USD","isArchived":false,"createdAt":1}]"""
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,$basePerson,"transactions":[{"id":1,"type":"EXPENSE","accountId":1,"amountMinor":100,"currencyCode":"USD","timestamp":1,"note":"","isSplit":false,"createdAt":1,"updatedAt":1}],"personEntries":[{"id":1,"personId":1,"direction":"THEY_OWE","amountMinor":100,"currencyCode":"USD","timestamp":1,"note":"","moveMoney":true,"accountId":1,"transactionId":1,"createdAt":1}]}"""
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,$basePerson,"transactions":[{"id":1,"type":"DEBT_OUT","accountId":1,"amountMinor":100,"currencyCode":"USD","timestamp":1,"note":"","isSplit":false,"personId":1,"createdAt":1,"updatedAt":1}],"personEntries":[{"id":1,"personId":1,"direction":"THEY_OWE","amountMinor":100,"currencyCode":"USD","timestamp":1,"note":"","moveMoney":true,"accountId":1,"transactionId":1,"createdAt":1},{"id":2,"personId":1,"direction":"THEY_OWE","amountMinor":100,"currencyCode":"USD","timestamp":1,"note":"","moveMoney":true,"accountId":1,"transactionId":1,"createdAt":1}]}"""
        )

        // ADJUSTMENT == 0, blank budget currency, balance overflow wrapped as BackupRestoreException
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,$baseAcc,"transactions":[{"id":1,"type":"ADJUSTMENT","accountId":1,"amountMinor":0,"currencyCode":"USD","timestamp":1,"note":"","isSplit":false,"createdAt":1,"updatedAt":1}]}"""
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"budgets":[{"id":1,"name":"B","limitMinor":100,"currencyCode":"  ","periodType":"MONTHLY","rolloverEnabled":false,"alertThresholdPct":80,"isActive":true,"createdAt":1}]}"""
        )
        assertBackupError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"accounts":[{"id":1,"name":"A","type":"REGULAR","currencyCode":"USD","initialBalanceMinor":100,"currentBalanceMinor":100,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1}],"transactions":[{"id":1,"type":"INCOME","accountId":1,"amountMinor":9223372036854775807,"currencyCode":"USD","timestamp":1,"note":"","isSplit":false,"createdAt":1,"updatedAt":1}]}"""
        )

        // Sentinel DB data must remain 100% intact after all rejected restores
        assertEquals(1, db.accountDao().getAllAccounts().size)
        assertEquals(777_00L, db.accountDao().getById(accId)!!.currentBalanceMinor)

        // Genuine v1.0.0 empty DB snapshot (all 12 arrays + metadata) restores cleanly
        val genuineV100Empty = """{"schemaVersion":1,"exportedAtMillis":1700000000000,"appVersion":"1.0.0","accounts":[],"categories":[],"tags":[],"transactions":[],"splitItems":[],"transactionTags":[],"budgets":[],"recurringRules":[],"exchangeRates":[],"customCurrencies":[],"persons":[],"personEntries":[]}"""
        val summary = backupManager.restoreFromJsonString(genuineV100Empty)
        assertEquals(0, summary.accountsRestored)
        assertEquals(0, db.accountDao().getAllAccounts().size)
    }

    @Test
    fun cryptoBackupHandles49ByteEmptyPayloadAndUnsupportedVersionAndFileUriPermission() = runTest {
        val encryptedEmpty = CryptoBackup.encrypt(ByteArray(0), "Pass#123")
        assertEquals(49, encryptedEmpty.size)
        assertTrue(CryptoBackup.isEncryptedBackup(encryptedEmpty))
        assertArrayEquals(ByteArray(0), CryptoBackup.decrypt(encryptedEmpty, "Pass#123"))

        val truncated = encryptedEmpty.copyOf(48)
        assertFalse(CryptoBackup.isEncryptedBackup(truncated))
        assertFalse(CryptoBackup.hasEncryptedMagic(truncated))

        val badVer = encryptedEmpty.copyOf()
        badVer[4] = 0x02
        assertTrue(CryptoBackup.hasEncryptedMagic(badVer))
        assertFalse(CryptoBackup.isEncryptedBackup(badVer))
        try {
            backupManager.restoreFromEncryptedBytes(badVer, "Pass#123")
            fail("Expected UNSUPPORTED_VERSION")
        } catch (e: BackupRestoreException) {
            assertEquals(BackupError.UNSUPPORTED_VERSION, e.errorCode)
        }

        // Non-content URI must return false for persisted write permission
        assertFalse(backupManager.hasPersistedWritePermission(Uri.parse("file:///tmp")))
        assertFalse(backupManager.hasPersistedWritePermission(Uri.parse("invalid-uri")))
    }

    // --- CSV ---

    @Test
    fun csvHardensFormulaTriggersPreservesRoundTripAndFixes1MoneyAndTransfers() = runTest {
        val riskyInputs = listOf(
            "=cmd", "+1+1", "-1+1", "@SUM(1)", "\t=1", "\r=1",
            " =1", "  =1", "\n=1", "\u200F=1", "\u202E=1", "\u2067=1", "\uFF1D1", "\uFF0B1", "\uFF0D1", "\uFF20x",
            "'-5", "'=literal", "'@alice", "'+1555", "'\ttab", "''=double", "'hello"
        )
        for (input in riskyInputs) {
            val escaped = CsvManager.neutralizeFormula(input)
            assertEquals("Bijective round-trip failed for <$input>", input, CsvManager.unescapeFormulaNeutralization(escaped))
            if (!input.startsWith("'h")) {
                assertTrue("Expected leading apostrophe for <$input>, got <$escaped>", escaped.startsWith("'"))
            }
        }

        // Full export -> clear -> re-import preserves apostrophe notes AND leading space/LF notes verbatim
        val accId = ledger.saveAccount(AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val expectedNotes = listOf("'-5", "'=literal", "'@alice", "'+1555", "'\ttab", " =1", "\n=1", "\u200F=1", "\uFF1D1")
        expectedNotes.forEach { n ->
            ledger.saveTransaction(TransactionEntity(type = TransactionType.EXPENSE, accountId = accId, amountMinor = 1_00L, currencyCode = "USD", note = n))
        }
        val exported = csvManager.exportOpenMoneyCsv()
        // Re-importing should detect all 9 as duplicates
        val dupRun = csvManager.importCsvAutoDetect(exported)
        assertEquals(0, dupRun.rowsImported)
        assertEquals(expectedNotes.size, dupRun.duplicatesSkipped)

        db.clearAllTables()
        val freshRun = csvManager.importCsvAutoDetect(exported)
        assertEquals(expectedNotes.size, freshRun.rowsImported)
        val actualNotes = db.transactionDao().getAllTransactions().map { it.note }.toSet()
        assertEquals(expectedNotes.toSet(), actualNotes)

        // Trailing chars after closing quote rejected; whitespace-only CSV is EMPTY_FILE
        try {
            CsvManager.parseCsvStrict("Note,Amt\n\"abc\"def,10\n")
            fail("Expected IllegalArgumentException for trailing chars after closing quote")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(CsvImportError.EMPTY_FILE, csvManager.importCsvAutoDetect("   \n  \t ").errorCode)
        assertEquals(CsvImportError.EMPTY_FILE, csvManager.import1MoneyCsv("   \n  ").errorCode)

        // Reordered/abbreviated 1Money CSV must NOT read AMOUNT into category
        db.clearAllTables()
        val reordered1Money = """
            DATE,TYPE,FROM ACCOUNT,AMOUNT,NOTES
            2026-01-01,Expense,Cash,42.50,Coffee
            2026-01-02,not_a_transfer_expense,Cash,10.00,BadType
        """.trimIndent()
        val r1 = csvManager.import1MoneyCsv(reordered1Money)
        assertEquals(1, r1.rowsImported)
        assertEquals(1, r1.rowsSkipped)
        assertFalse(db.categoryDao().getAllCategories().any { it.name == "42.50" })
        assertEquals("Coffee", db.transactionDao().getAllTransactions().single().note)

        // Russian "счет" header auto-detects and imports cleanly
        db.clearAllTables()
        val ru1Money = """
            Дата,Тип,Счет,На счет,Сумма,Валюта
            2026-02-01,Расход,Наличные,Еда,100,RUB
        """.trimIndent()
        val ruSummary = csvManager.importCsvAutoDetect(ru1Money)
        assertEquals(1, ruSummary.rowsImported)

        // Colliding transfer & blank-source transfer must NOT create orphan accounts
        db.clearAllTables()
        ledger.saveAccount(AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 100_00L))
        val badTransfers = """
            Date,Type,Account,ToAccount,Category,Subcategory,Amount,Currency,ToAmount,ToCurrency,Tags,Note
            2026-10-01,TRANSFER,Cash (EUR),Cash,,,10,EUR,10,EUR,,collide
            2026-10-02,TRANSFER,,Cash,,,10,USD,10,USD,,blankSrc
        """.trimIndent()
        val txSummary = csvManager.importCsvAutoDetect(badTransfers)
        assertEquals(0, txSummary.rowsImported)
        assertEquals(2, txSummary.rowsSkipped)
        assertEquals(0, txSummary.accountsCreated)
        assertEquals(1, db.accountDao().getAllAccounts().size)

        // Same day/amount/blank note across different categories (Food vs Transit) NOT falsely deduplicated
        val diffCatCsv = """
            Date,Type,Account,ToAccount,Category,Subcategory,Amount,Currency,ToAmount,ToCurrency,Tags,Note
            2026-10-01,EXPENSE,Cash,,Food,,10,USD,,,,
            2026-10-01,EXPENSE,Cash,,Transit,,10,USD,,,,
        """.trimIndent()
        val catRes = csvManager.importCsvAutoDetect(diffCatCsv)
        assertEquals(2, catRes.rowsImported)
        assertEquals(0, catRes.duplicatesSkipped)
    }

    // --- PDF ---

    @Test
    fun pdfSanitizesAllCurrencySymbolsAndFormatsNegativeAdjustmentCleanly() {
        // Every single CurrencyCatalog symbol must sanitize without producing '?'
        for (currency in CurrencyCatalog.defaultCurrencies) {
            val sanitized = PdfReportGenerator.sanitizeTextForPdf(currency.symbol)
            assertFalse("Currency ${currency.code} symbol '${currency.symbol}' produced '?' -> '$sanitized'", '?' in sanitized)
        }
        assertEquals("1 234,50 EUR ", PdfReportGenerator.sanitizeTextForPdf("1\u202F234,50 €"))
        assertEquals("1 234,50 EUR ", PdfReportGenerator.sanitizeTextForPdf("1\u00A0234,50 €"))
        assertEquals("-10", PdfReportGenerator.sanitizeTextForPdf("\u221210"))
        assertEquals("'hi' \"yo\"", PdfReportGenerator.sanitizeTextForPdf("‘hi’ “yo”"))
        assertEquals("123.45", PdfReportGenerator.sanitizeTextForPdf("١٢٣٫٤٥"))
        assertEquals("678", PdfReportGenerator.sanitizeTextForPdf("۶۷۸"))
        assertFalse('?' in PdfReportGenerator.sanitizeTextForPdf("KGS: 100 с"))

        val acc = AccountEntity(id = 1L, name = "Wallet", currencyCode = "USD", initialBalanceMinor = 100_00L)
        val period = PeriodCalculator.currentPeriod(PeriodType.MONTH, LocalDate.of(2026, 12, 1))
        val negAdj = TransactionWithDetails(
            transaction = TransactionEntity(
                id = 1L, type = TransactionType.ADJUSTMENT, accountId = 1L,
                amountMinor = -5_00L, currencyCode = "USD",
                timestamp = period.startEpochMillis() + 1_000L, note = "negAdj"
            ),
            account = acc, toAccount = null, category = null, subcategory = null,
            splitItems = emptyList(), tags = emptyList()
        )
        val posAdj = negAdj.copy(transaction = negAdj.transaction.copy(id = 2L, amountMinor = 5_00L, note = "posAdj"))
        val lines = PdfReportGenerator.buildPlainReportLines(
            period, CurrencyCatalog.find("USD"), emptyList(),
            100_00L, 0L, 0L, listOf(acc), emptyList(), listOf(negAdj, posAdj), PdfLabels(), Locale.US
        )
        val negLine = lines.first { it.contains("negAdj") }
        val posLine = lines.first { it.contains("posAdj") }
        assertTrue("Expected -$5.00 in $negLine", negLine.contains("| -$5.00 |"))
        assertFalse("Unexpected +/- double sign in $negLine", negLine.contains("±") || negLine.contains("+/--"))
        assertTrue("Expected +$5.00 in $posLine", posLine.contains("| +$5.00 |"))
    }

    // --- Money, Calculator, Period, AppPreferences ---

    @Test
    fun moneyParserCalculatorPeriodAndLockoutEdgeCases() {
        assertEquals(12L, MoneyMath.parseToMinorUnits("0,123", 2))
        assertEquals(50L, MoneyMath.parseToMinorUnits("0,500", 2))
        assertEquals(-12L, MoneyMath.parseToMinorUnits("-0,123", 2))
        assertNull(MoneyMath.parseToMinorUnits("00,500", 2))
        assertNull(MoneyMath.parseToMinorUnits("0.123.456", 0))
        assertNull(MoneyMath.parseToMinorUnits("0,123,456", 0))
        assertNull(MoneyMath.parseToMinorUnits("1.234,", 2))
        assertNull(MoneyMath.parseToMinorUnits("12 34", 2))
        assertNull(MoneyMath.parseExchangeRate("00,500"))
        assertNull(MoneyMath.parseExchangeRate("0,123,456"))
        assertNull(MoneyMath.parseExchangeRate("0.123,45"))
        assertNull(MoneyMath.parseExchangeRate("1.234,"))
        assertNull(MoneyMath.parseExchangeRate("12 34"))
        assertEquals(0, MoneyMath.parseExchangeRate("0,500")!!.compareTo(BigDecimal("0.5")))
        assertEquals(1234_50L, MoneyMath.parseToMinorUnits("1\u202F234,50", 2))

        assertEquals("100+-5", CalculatorEngine.applyPercent("100+-5", 2))
        assertEquals("100×-0.05", CalculatorEngine.applyPercent("100×-5", 2))
        assertEquals("100+-50", CalculatorEngine.applyPercent("100+-50", 2))
        assertEquals("100++5", CalculatorEngine.applyPercent("100++5", 2))
        assertTrue(CalculatorEngine.hasOperator("100\u221250"))
        assertEquals("100\u221250", CalculatorEngine.applyPercent("100\u221250", 2))
        assertEquals("100.5\u22125.", CalculatorEngine.appendDecimal("100.5\u22125"))
        assertEquals("10+", CalculatorEngine.appendOperator("10+.", '+'))

        val anchor = LocalDate.of(2025, 12, 22)
        listOf(PeriodType.DAY, PeriodType.WEEK, PeriodType.BIWEEK, PeriodType.MONTH, PeriodType.YEAR).forEach { type ->
            val p = PeriodCalculator.currentPeriod(type, anchor)
            val shiftedPos = PeriodCalculator.shift(p, Long.MAX_VALUE)
            val shiftedNeg = PeriodCalculator.shift(p, Long.MIN_VALUE)
            assertTrue("Expected forward shift for $type", shiftedPos.startDate.isAfter(p.startDate))
            assertTrue("Expected backward shift for $type", shiftedNeg.startDate.isBefore(p.startDate))
        }
        val custom = PeriodCalculator.currentPeriod(PeriodType.CUSTOM, anchor)
        assertTrue(PeriodCalculator.shift(custom, Long.MAX_VALUE).startDate.isAfter(custom.startDate))

        // Lockout overflow & wall-clock skew cap
        assertEquals(Long.MAX_VALUE, AppPreferences.computeLockoutUntilMillis(5, Long.MAX_VALUE - 1_000L))
        assertTrue(UserPreferences(pinLockoutUntilMillis = Long.MAX_VALUE).isPinLockedOut(Long.MAX_VALUE - 1_000L))
        assertFalse(UserPreferences(pinLockoutUntilMillis = 10_000_000_000L).isPinLockedOut(1_000L))
    }

    // --- Ledger, Recurring, Categories, Receipts, Request Codes ---

    @Test
    fun ledgerCurrencyDebtRecurringIsolationCascadesAndReceipts() = runTest {
        val usdAcc = ledger.saveAccount(AccountEntity(name = "USD", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val sypAcc = ledger.saveAccount(AccountEntity(name = "SYP", currencyCode = "SYP", initialBalanceMinor = 1_000_000L))
        val foodCat = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        val subCat = finance.saveCategory(CategoryEntity(name = "FastFood", kind = CategoryKind.EXPENSE, parentId = foodCat))
        val incomeCat = finance.saveCategory(CategoryEntity(name = "Salary", kind = CategoryKind.INCOME))

        // EXPENSE currency normalized to account currency
        val expId = ledger.saveTransaction(
            TransactionEntity(type = TransactionType.EXPENSE, accountId = usdAcc, amountMinor = 10_00L, currencyCode = "EUR")
        )
        assertEquals("USD", db.transactionDao().getById(expId)!!.currencyCode)

        // Cross-currency TRANSFER with null toAmountMinor rejected
        try {
            ledger.saveTransaction(TransactionEntity(type = TransactionType.TRANSFER, accountId = usdAcc, toAccountId = sypAcc, amountMinor = 10_00L, toAmountMinor = null))
            fail("Expected IllegalArgumentException for cross-currency transfer with null toAmountMinor")
        } catch (_: IllegalArgumentException) {
        }

        // DEBT_OUT account currency switch rejected
        val personId = ledger.savePerson(PersonEntity(name = "Nadia", currencyCode = "USD"))
        val entryId = ledger.recordPersonEntry(personId, DebtDirection.THEY_OWE, 100_00L, "USD", moveMoney = true, accountId = usdAcc)
        val debtTx = db.transactionDao().getById(db.personDao().getEntryById(entryId)!!.transactionId!!)!!
        try {
            ledger.saveTransaction(debtTx.copy(accountId = sypAcc, amountMinor = 1_300_000L))
            fail("Expected IllegalArgumentException on debt account currency change")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(100_00L, db.personDao().getEntryById(entryId)!!.amountMinor)

        // recordPersonEntry invalid moveMoney / accountAmountMinor rejected
        try {
            ledger.recordPersonEntry(personId, DebtDirection.THEY_OWE, 50_00L, "USD", moveMoney = true, accountId = null)
            fail("Expected IllegalArgumentException for moveMoney with null accountId")
        } catch (_: IllegalArgumentException) {
        }
        try {
            ledger.recordPersonEntry(personId, DebtDirection.THEY_OWE, 50_00L, "USD", moveMoney = true, accountId = sypAcc, accountAmountMinor = -99L)
            fail("Expected IllegalArgumentException for negative accountAmountMinor")
        } catch (_: IllegalArgumentException) {
        }

        // Corrupted recurring rule isolated without blocking valid rule
        val zone = ZoneId.systemDefault()
        val due = LocalDate.of(2026, 1, 25).atStartOfDay(zone).toInstant().toEpochMilli()
        val runNow = LocalDate.of(2026, 1, 26).atStartOfDay(zone).toInstant().toEpochMilli()
        val badRuleId = db.recurringRuleDao().insert(
            RecurringRuleEntity(title = "Corrupt", type = TransactionType.EXPENSE, accountId = usdAcc, amountMinor = 0L, currencyCode = "USD", nextDueMillis = due, autoPost = true)
        )
        val goodRuleId = finance.saveRecurringRule(
            RecurringRuleEntity(title = "Good", type = TransactionType.EXPENSE, accountId = usdAcc, amountMinor = 15_00L, currencyCode = "EUR", nextDueMillis = due, autoPost = true)
        )
        assertEquals("USD", db.recurringRuleDao().getById(goodRuleId)!!.currencyCode)
        val runRes = finance.processDueRecurringRules(runNow)
        assertEquals(1, runRes.autoPostedCount)
        assertFalse(db.recurringRuleDao().getById(badRuleId)!!.isActive)
        assertEquals(LocalDate.of(2026, 2, 25), Instant.ofEpochMilli(db.recurringRuleDao().getById(goodRuleId)!!.nextDueMillis).atZone(zone).toLocalDate())

        // saveRecurringRule rejects DEBT_OUT & ghost ID; computeNextDueMillis(YEARLY, Int.MAX_VALUE) clamped
        try {
            finance.saveRecurringRule(RecurringRuleEntity(title = "DebtRule", type = TransactionType.DEBT_OUT, accountId = usdAcc, amountMinor = 10_00L, currencyCode = "USD", nextDueMillis = due))
            fail("Expected IllegalArgumentException for DEBT_OUT recurring rule")
        } catch (_: IllegalArgumentException) {
        }
        try {
            finance.saveRecurringRule(RecurringRuleEntity(id = 8888L, title = "Ghost", type = TransactionType.EXPENSE, accountId = usdAcc, amountMinor = 10_00L, currencyCode = "USD", nextDueMillis = due))
            fail("Expected IllegalStateException for ghost recurring rule id")
        } catch (_: IllegalStateException) {
        }
        assertTrue(finance.computeNextDueMillis(due, RecurrenceFrequency.YEARLY, Int.MAX_VALUE) > due)

        // confirmPendingRecurringRule rejects past endDateMillis & future nextDueMillis
        val pastEndId = finance.saveRecurringRule(
            RecurringRuleEntity(title = "Expired", type = TransactionType.EXPENSE, accountId = usdAcc, amountMinor = 5_00L, currencyCode = "USD", nextDueMillis = due, endDateMillis = due - 10_000L, autoPost = false, pendingConfirmation = true)
        )
        assertFalse(finance.confirmPendingRecurringRule(pastEndId, runNow))
        assertFalse(db.recurringRuleDao().getById(pastEndId)!!.isActive)
        val futurePendingId = finance.saveRecurringRule(
            RecurringRuleEntity(title = "Future", type = TransactionType.EXPENSE, accountId = usdAcc, amountMinor = 5_00L, currencyCode = "USD", nextDueMillis = runNow + 86_400_000L, autoPost = false, pendingConfirmation = true)
        )
        assertFalse(finance.confirmPendingRecurringRule(futurePendingId, runNow))

        // Real multi-thread concurrent recurring confirm posts once
        val raceRuleId = finance.saveRecurringRule(
            RecurringRuleEntity(title = "Race", type = TransactionType.EXPENSE, accountId = usdAcc, amountMinor = 5_00L, currencyCode = "USD", nextDueMillis = due, autoPost = false, pendingConfirmation = true)
        )
        val multiConfirms = runBlocking(Dispatchers.Default) {
            (1..8).map { async { finance.confirmPendingRecurringRule(raceRuleId, runNow) } }.awaitAll()
        }
        assertEquals(1, multiConfirms.count { it })

        // saveBudget rejects ghost ID & clamps alertThresholdPct; breakdown checks category kind
        try {
            finance.saveBudget(BudgetEntity(id = 7777L, name = "Ghost", limitMinor = 100_00L, currencyCode = "USD"))
            fail("Expected IllegalStateException for ghost budget id")
        } catch (_: IllegalStateException) {
        }
        val bProg = finance.computeBudgetProgressList(
            listOf(BudgetEntity(id = 1L, name = "ZeroPct", limitMinor = 100_00L, currencyCode = "USD", alertThresholdPct = 0)),
            emptyList(), emptyList(), emptyMap(), emptyList(), "USD", 1, LocalDate.of(2026, 1, 15)
        ).single()
        assertFalse(bProg.isWarning)

        val splitTxId = ledger.saveTransaction(
            TransactionEntity(type = TransactionType.EXPENSE, accountId = usdAcc, amountMinor = 30_00L, currencyCode = "USD", isSplit = true),
            splitItems = listOf(
                SplitItemEntity(transactionId = 0L, categoryId = foodCat, amountMinor = 10_00L),
                SplitItemEntity(transactionId = 0L, categoryId = incomeCat, amountMinor = 20_00L)
            )
        )
        val subTxId = ledger.saveTransaction(
            TransactionEntity(type = TransactionType.EXPENSE, accountId = usdAcc, categoryId = subCat, amountMinor = 12_00L, currencyCode = "USD")
        )
        val breakdown = finance.computeCategoryBreakdown(
            finance.observeAllTransactionsWithDetails().first(),
            finance.observeAllCategories().first(),
            CategoryKind.EXPENSE,
            PeriodCalculator.currentPeriod(PeriodType.MONTH),
            "USD", emptyMap(), emptyList()
        )
        assertFalse(breakdown.any { it.category.id == incomeCat })
        assertTrue(breakdown.any { it.category.name == "Uncategorized" })

        // deleteCategory clears sub.id as categoryId AND split_items.categoryId -> -1
        finance.deleteCategory(db.categoryDao().getById(foodCat)!!)
        assertNull(db.transactionDao().getById(subTxId)!!.categoryId)
        val splitsAfter = db.transactionDao().getSplitItemsForTransaction(splitTxId)
        assertTrue(splitsAfter.any { it.categoryId == -1L })
        assertTrue(splitsAfter.none { it.categoryId == foodCat })

        // deleteAccount handles dangling transfer destination gracefully
        val tempAcc = ledger.saveAccount(AccountEntity(name = "Temp", currencyCode = "USD", initialBalanceMinor = 50_00L))
        db.transactionDao().insert(
            TransactionEntity(type = TransactionType.TRANSFER, accountId = tempAcc, toAccountId = 999999L, amountMinor = 10_00L, toAmountMinor = 10_00L, currencyCode = "USD", toCurrencyCode = "USD")
        )
        ledger.deleteAccount(tempAcc)
        assertNull(db.accountDao().getById(tempAcc))

        // ReceiptStorage directory/traversal/overflow protection
        val receiptsDir = File(context.filesDir, "receipts").apply { mkdirs() }
        val subDir = File(receiptsDir, "sub_empty").apply { mkdirs() }
        assertFalse(receiptStorage.isSafeReceiptPath("${subDir.absolutePath}/"))
        assertFalse(receiptStorage.isSafeReceiptPath("${receiptsDir.absolutePath}/a\\b"))
        assertFalse(receiptStorage.isSafeReceiptPath("${receiptsDir.absolutePath}/foo/../bar.jpg"))
        receiptStorage.deleteReceipt(subDir.absolutePath)
        assertTrue("Directory must not be deleted", subDir.exists())

        val exportsDir = File(context.cacheDir, "m1r2_exports").apply { mkdirs() }
        val recent = File(exportsDir, "recent.pdf").apply { writeText("ok"); setLastModified(100_000L) }
        assertEquals(0, ReceiptStorage.pruneOldExports(exportsDir, Long.MAX_VALUE, -1_000L))
        assertTrue(recent.exists())

        // requestCodeFor collision checks
        assertNotEquals(
            RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_RECURRING, 0L),
            RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_RECURRING, -1L)
        )
        assertNotEquals(
            RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_RECURRING, 1L),
            RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_CARD_DUE, 2319463423L)
        )
        assertNotEquals(
            RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_RECURRING, 4294967297L),
            RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_RECURRING, 8589934594L)
        )
    }
}
