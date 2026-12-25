package io.openmoney.app

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import io.openmoney.app.core.money.CalculatorEngine
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.core.prefs.AppPreferences
import io.openmoney.app.core.security.CryptoBackup
import io.openmoney.app.core.security.PinHasher
import io.openmoney.app.data.backup.BackupError
import io.openmoney.app.data.backup.BackupManager
import io.openmoney.app.data.backup.BackupRestoreException
import io.openmoney.app.data.backup.BackupSnapshot
import io.openmoney.app.data.backup.CsvImportError
import io.openmoney.app.data.backup.CsvManager
import io.openmoney.app.data.backup.PdfLabels
import io.openmoney.app.data.backup.PdfReportGenerator
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.BudgetEntity
import io.openmoney.app.data.local.BudgetPeriod
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.local.PersonEntryEntity
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.SplitItemEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.FinanceRepository
import io.openmoney.app.data.repository.LedgerRepository
import io.openmoney.app.data.repository.ReceiptStorage
import io.openmoney.app.data.worker.AutoBackupWorker
import io.openmoney.app.data.worker.RecurringTransactionWorker
import io.openmoney.app.widget.BalanceSummaryWidget
import io.openmoney.app.widget.QuickAddWidget
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
class M1CoreAndBackupTest {

    private lateinit var context: Context
    private lateinit var db: OpenMoneyDatabase
    private lateinit var receiptStorage: ReceiptStorage
    private lateinit var ledger: LedgerRepository
    private lateinit var finance: FinanceRepository
    private lateinit var backupManager: BackupManager
    private lateinit var csvManager: CsvManager
    private val leninentJson = Json { ignoreUnknownKeys = true }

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
        File(context.cacheDir, "exports_test").deleteRecursively()
    }

    // --- Backup Validation, Security, SQLite Export & Auto-Backup (C1, M7, M8, m9, m12) ---

    @Test
    fun backupRestoreRejectsInvalidPayloadsWithoutWipingExistingData() = runTest {
        val accId = ledger.saveAccount(AccountEntity(name = "SafeCash", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val catId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        ledger.saveTransaction(
            TransactionEntity(type = TransactionType.EXPENSE, accountId = accId, categoryId = catId, amountMinor = 20_00L, currencyCode = "USD")
        )

        suspend fun assertRestoreError(expected: BackupError, payload: String) {
            try {
                backupManager.restoreFromJsonString(payload)
                fail("Expected BackupRestoreException($expected)")
            } catch (e: BackupRestoreException) {
                assertEquals(expected, e.errorCode)
            }
            // Existing data must remain 100% untouched!
            assertEquals(1, db.accountDao().getAllAccounts().size)
            assertEquals(480_00L, db.accountDao().getById(accId)!!.currentBalanceMinor)
            assertEquals(1, db.transactionDao().getAllTransactions().size)
        }

        assertRestoreError(BackupError.INVALID_FORMAT, "{}")
        assertRestoreError(BackupError.INVALID_FORMAT, """{"hello":"world"}""")
        assertRestoreError(BackupError.INVALID_FORMAT, "[]")
        assertRestoreError(BackupError.UNSUPPORTED_VERSION, """{"schemaVersion":99,"accounts":[]}""")
        assertRestoreError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"accounts":[{"id":1,"name":"X","type":"BAD_TYPE","currencyCode":"USD","initialBalanceMinor":0,"currentBalanceMinor":0,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1}]}"""
        )
        assertRestoreError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"tags":[{"id":1,"name":"Work","colorHex":0},{"id":2,"name":"work","colorHex":0}]}"""
        )
        assertRestoreError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"accounts":[{"id":1,"name":"A","type":"REGULAR","currencyCode":"USD","initialBalanceMinor":0,"currentBalanceMinor":0,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1}],"transactions":[{"id":1,"type":"EXPENSE","accountId":999,"amountMinor":100,"currencyCode":"USD","timestamp":1,"note":"","isSplit":false,"createdAt":1,"updatedAt":1}]}"""
        )
        assertRestoreError(
            BackupError.CORRUPTED_DATA,
            """{"schemaVersion":1,"accounts":[{"id":1,"name":"A","type":"REGULAR","currencyCode":"USD","initialBalanceMinor":0,"currentBalanceMinor":0,"iconKey":"w","colorHex":0,"excludeFromTotal":false,"isArchived":false,"sortOrder":0,"createdAt":1}],"recurringRules":[{"id":1,"title":"R","type":"EXPENSE","accountId":1,"amountMinor":100,"currencyCode":"USD","frequency":"MONTHLY","intervalCount":0,"nextDueMillis":1,"autoPost":true,"pendingConfirmation":false,"note":"","isActive":true,"createdAt":1}]}"""
        )
    }

    @Test
    fun backupUsesBuildConfigVersionDefaultsOldSnapshotStripsUnsafeReceiptsAndRestoresAll12Tables() = runTest {
        val receiptsDir = File(context.filesDir, "receipts").apply { mkdirs() }
        val safeReceipt = File(receiptsDir, "receipt_ok.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        finance.saveCustomCurrency("GOLD", "Gold Gram", "g", 3)
        finance.saveExchangeRate("USD", "SYP", BigDecimal("13000"))
        val cashId = ledger.saveAccount(AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val bankId = ledger.saveAccount(AccountEntity(name = "Bank", currencyCode = "USD", initialBalanceMinor = 1000_00L))
        val foodId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        val subId = finance.saveCategory(CategoryEntity(name = "Groceries", kind = CategoryKind.EXPENSE, parentId = foodId))
        val tagId = finance.createOrGetTag("weekly")
        ledger.saveTransaction(
            tx = TransactionEntity(
                type = TransactionType.EXPENSE,
                accountId = cashId,
                amountMinor = 50_00L,
                currencyCode = "USD",
                isSplit = true,
                receiptPath = safeReceipt.absolutePath,
                note = "Split with receipt"
            ),
            splitItems = listOf(SplitItemEntity(transactionId = 0L, categoryId = foodId, subcategoryId = subId, amountMinor = 50_00L)),
            tagIds = listOf(tagId)
        )
        ledger.saveTransaction(
            TransactionEntity(
                type = TransactionType.TRANSFER,
                accountId = bankId,
                toAccountId = cashId,
                amountMinor = 100_00L,
                toAmountMinor = 100_00L,
                currencyCode = "USD",
                toCurrencyCode = "USD",
                receiptPath = "/etc/passwd"
            )
        )
        finance.saveBudget(BudgetEntity(name = "Overall", categoryId = null, limitMinor = 300_00L, currencyCode = "USD"))
        finance.saveRecurringRule(
            RecurringRuleEntity(
                title = "Sub",
                type = TransactionType.EXPENSE,
                accountId = bankId,
                categoryId = foodId,
                amountMinor = 10_00L,
                currencyCode = "USD",
                nextDueMillis = System.currentTimeMillis() + 86_400_000L
            )
        )
        val personId = ledger.savePerson(PersonEntity(name = "Sami", currencyCode = "USD"))
        ledger.recordPersonEntry(personId, DebtDirection.THEY_OWE, 25_00L, "USD", moveMoney = true, accountId = cashId)

        val snap = backupManager.createSnapshot()
        assertEquals(BuildConfig.VERSION_NAME, snap.appVersion)

        // Old backup missing appVersion defaults to "1.0.0"
        val oldSnap = leninentJson.decodeFromString<BackupSnapshot>("""{"schemaVersion":1}""")
        assertEquals("1.0.0", oldSnap.appVersion)

        val encrypted = backupManager.exportEncryptedBytes("Strong#Pass1")
        assertTrue(CryptoBackup.isEncryptedBackup(encrypted))
        assertFalse(CryptoBackup.isEncryptedBackup(byteArrayOf('O'.code.toByte(), 'M'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), 0x01)))
        assertFalse(CryptoBackup.isEncryptedBackup("not encrypted".toByteArray()))

        // Wrong password returns typed WRONG_PASSWORD
        try {
            backupManager.restoreFromEncryptedBytes(encrypted, "WrongPass")
            fail("Expected WRONG_PASSWORD")
        } catch (e: BackupRestoreException) {
            assertEquals(BackupError.WRONG_PASSWORD, e.errorCode)
        }

        // Corrupted magic returns INVALID_FORMAT
        try {
            backupManager.restoreFromEncryptedBytes("plain json".toByteArray(), "Strong#Pass1")
            fail("Expected INVALID_FORMAT")
        } catch (e: BackupRestoreException) {
            assertEquals(BackupError.INVALID_FORMAT, e.errorCode)
        }

        // Clear DB and restore encrypted 12-table backup
        db.clearAllTables()
        val summary = backupManager.restoreFromEncryptedBytes(encrypted, "Strong#Pass1")
        assertEquals(2, summary.accountsRestored)
        assertEquals(2, summary.categoriesRestored)
        assertEquals(3, summary.transactionsRestored)
        assertEquals(1, db.currencyDao().getAllCustomCurrencies().size)
        assertEquals(1, db.currencyDao().getAllExchangeRates().size)
        assertEquals(1, db.tagDao().getAllTags().size)
        assertEquals(1, db.transactionDao().getAllSplitItems().size)
        assertEquals(1, db.transactionDao().getAllTransactionTags().size)
        assertEquals(1, db.budgetDao().getAllBudgets().size)
        assertEquals(1, db.recurringRuleDao().getAllRules().size)
        assertEquals(1, db.personDao().getAllPersons().size)
        assertEquals(1, db.personDao().getAllEntries().size)

        val restoredTxs = db.transactionDao().getAllTransactions()
        assertTrue(restoredTxs.any { it.receiptPath == safeReceipt.absolutePath })
        assertTrue(restoredTxs.none { it.receiptPath == "/etc/passwd" })
        // Balances recomputed atomically: Cash = 500 - 50 + 100 - 25 = 525; Bank = 1000 - 100 = 900
        assertEquals(525_00L, db.accountDao().getById(cashId)!!.currentBalanceMinor)
        assertEquals(900_00L, db.accountDao().getById(bankId)!!.currentBalanceMinor)
    }

    @Test
    fun exportRawSqliteProducesValidDatabaseAndCleansTempFile() = runTest {
        val dbName = "sqlite_export_test.db"
        context.deleteDatabase(dbName)
        val fileDb = Room.databaseBuilder(context, OpenMoneyDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        val outFile = File(context.cacheDir, "exported_copy.db")
        try {
            val fileLedger = LedgerRepository(fileDb)
            val fileBackup = BackupManager(context, fileDb, fileLedger)
            fileLedger.saveAccount(AccountEntity(name = "Persisted", currencyCode = "USD", initialBalanceMinor = 123_45L))

            val beforeTempCount = context.cacheDir.listFiles()?.count { it.name.startsWith("openmoney_export_") } ?: 0
            val out = ByteArrayOutputStream()
            val ok = fileBackup.exportRawSqlite(out)
            assertTrue(ok)
            assertTrue(out.size() > 0)
            val afterTempCount = context.cacheDir.listFiles()?.count { it.name.startsWith("openmoney_export_") } ?: 0
            assertEquals(beforeTempCount, afterTempCount)

            outFile.writeBytes(out.toByteArray())
            val opened = android.database.sqlite.SQLiteDatabase.openDatabase(
                outFile.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            )
            try {
                val integrity = opened.rawQuery("PRAGMA integrity_check", null).use { c ->
                    c.moveToFirst()
                    c.getString(0)
                }
                assertEquals("ok", integrity)
                val count = opened.rawQuery("SELECT COUNT(*) FROM accounts", null).use { c ->
                    c.moveToFirst()
                    c.getInt(0)
                }
                assertEquals(1, count)
            } finally {
                opened.close()
            }
        } finally {
            fileDb.close()
            outFile.delete()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun autoBackupHandlesMissingPermissionAndWorkerReturnsSuccessWhenDisabled() = runTest {
        val fakeUri = Uri.parse("content://com.example.docs/tree/missing")
        assertFalse(backupManager.hasPersistedWritePermission(fakeUri))
        assertFalse(backupManager.runAutoBackupToFolder(fakeUri, retentionCount = 5))

        val worker = TestListenableWorkerBuilder<AutoBackupWorker>(context).build()
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)
    }

    // --- CSV Security, BOM, RFC 4180, Strict Dates & Duplicate Detection (C2, M2, M3) ---

    @Test
    fun csvFormulaInjectionNeutralizationBomRfc4180StrictDatesAndDuplicateDetection() = runTest {
        val cashId = ledger.saveAccount(AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 100_00L))
        val bankId = ledger.saveAccount(AccountEntity(name = "Bank", currencyCode = "USD", initialBalanceMinor = 100_00L))
        ledger.saveTransaction(
            TransactionEntity(type = TransactionType.EXPENSE, accountId = cashId, amountMinor = 12_00L, currencyCode = "USD", note = "=SUM(A1)")
        )
        ledger.saveTransaction(
            TransactionEntity(type = TransactionType.ADJUSTMENT, accountId = bankId, amountMinor = -5_00L, currencyCode = "USD", note = "+CMD|calc")
        )

        val csv = csvManager.exportOpenMoneyCsv()
        assertTrue("Expected UTF-8 BOM", csv.startsWith("\uFEFF"))
        assertTrue("Expected formula neutralization on note", csv.contains("'=SUM(A1)"))
        assertTrue("Expected formula neutralization on + note", csv.contains("'+CMD|calc"))
        assertTrue("Numeric negative adjustment must NOT be prefixed with apostrophe", csv.contains(",-5,USD,"))

        // Re-importing formula-neutralized CSV restores original note text & skips duplicates
        val dupSummary = csvManager.importCsvAutoDetect(csv)
        assertEquals(0, dupSummary.rowsImported)
        assertEquals(2, dupSummary.duplicatesSkipped)

        db.clearAllTables()
        val freshSummary = csvManager.importCsvAutoDetect(csv)
        assertEquals(2, freshSummary.rowsImported)
        val notes = db.transactionDao().getAllTransactions().map { it.note }.toSet()
        assertTrue("=SUM(A1)" in notes)
        assertTrue("+CMD|calc" in notes)

        // Mid-field quote must NOT enter quoted mode
        val midQuoteRows = CsvManager.parseCsvStrict("Note,Amount\n12\" pizza,10\nCoffee,4\n")
        assertEquals(3, midQuoteRows.size)
        assertEquals("12\" pizza", midQuoteRows[1][0])

        // Unclosed quote returns typed error
        val unclosed = csvManager.importCsvAutoDetect("Date,Type,Account,Amount\n2026-10-01,EXPENSE,Cash,\"unclosed")
        assertEquals(CsvImportError.UNCLOSED_QUOTE, unclosed.errorCode)

        // Unrecognized header returns typed error
        val badHeader = csvManager.importCsvAutoDetect("ColA,ColB,ColC\n1,2,3")
        assertEquals(CsvImportError.INVALID_HEADER, badHeader.errorCode)

        // Strict date parsing rejects invalid & non-existent calendar dates; accepts ISO-8601 Z
        assertNull(CsvManager.parseFlexibleDateMillisOrNull("not-a-date"))
        assertNull(CsvManager.parseFlexibleDateMillisOrNull("2026-02-31"))
        assertNull(CsvManager.parseFlexibleDateMillisOrNull(""))
        assertNotNull(CsvManager.parseFlexibleDateMillisOrNull("2026-10-05T14:30:00Z"))
        assertNotNull(CsvManager.parseFlexibleDateMillisOrNull("2026-10-05T14:30:00+03:00"))
        val dayFirst = CsvManager.parseFlexibleDateMillisOrNull("05/10/2026", preferDayFirst = true)!!
        assertEquals(LocalDate.of(2026, 10, 5), Instant.ofEpochMilli(dayFirst).atZone(ZoneId.systemDefault()).toLocalDate())

        // Invalid transfers, zero adjustment, DEBT_* rows skipped; 2 identical coffees in one CSV both imported
        db.clearAllTables()
        val mixedCsv = """
            Date,Type,Account,ToAccount,Category,Subcategory,Amount,Currency,ToAmount,ToCurrency,Tags,Note
            2026-10-01,EXPENSE,Cash,,Food,,3.50,USD,,,,Coffee
            2026-10-01,EXPENSE,Cash,,Food,,3.50,USD,,,,Coffee
            2026-10-01,TRANSFER,Cash,,Food,,10,USD,,USD,,MissingDest
            2026-10-01,TRANSFER,Cash,Cash,,,10,USD,10,USD,,SelfTransfer
            2026-10-01,TRANSFER,Cash,SYPCash,,,10,USD,,SYP,,BlankCrossCurrency
            2026-10-01,ADJUSTMENT,Cash,,,,0,USD,,,,ZeroAdj
            2026-10-01,DEBT_OUT,Cash,,,,20,USD,,,,NoPersonEntry
            2026-02-31,EXPENSE,Cash,,Food,,5,USD,,,,BadDate
        """.trimIndent()
        val mixedSummary = csvManager.importCsvAutoDetect(mixedCsv)
        assertEquals(2, mixedSummary.rowsImported)
        assertEquals(6, mixedSummary.rowsSkipped)
        assertEquals(-7_00L, db.accountDao().findByName("Cash")!!.currentBalanceMinor)
    }

    // --- PDF Report Generation (M5, M6, m5) ---

    @Test
    fun pdfGeneratorValidatesXrefNoDoubleHeaderLineWrapArchivedAccountsAndTransliterations() = runTest {
        val archivedAcc = AccountEntity(name = "OldArchived", currencyCode = "USD", isArchived = true, initialBalanceMinor = 100L)
        val catId = finance.saveCategory(CategoryEntity(name = "Dining", kind = CategoryKind.EXPENSE))
        val cashId = ledger.saveAccount(AccountEntity(name = "MainTRY", currencyCode = "TRY", initialBalanceMinor = 1000_00L))
        val longNote = "VeryLongReceiptDescription " + "word ".repeat(40) + "(parens) \\slash"
        ledger.saveTransaction(
            tx = TransactionEntity(
                type = TransactionType.EXPENSE,
                accountId = cashId,
                amountMinor = 50_00L,
                currencyCode = "TRY",
                isSplit = true,
                note = longNote
            ),
            splitItems = listOf(SplitItemEntity(transactionId = 0L, categoryId = catId, amountMinor = 50_00L))
        )

        val period = PeriodCalculator.currentPeriod(PeriodType.MONTH)
        val txs = finance.observeAllTransactionsWithDetails().first()
        val breakdown = finance.computeCategoryBreakdown(
            txs,
            finance.observeAllCategories().first(),
            CategoryKind.EXPENSE,
            period,
            "TRY",
            emptyMap(),
            emptyList()
        )

        // Archived-only report must skip "Accounts" heading
        val archivedLines = PdfReportGenerator.buildPlainReportLines(
            period = period,
            baseCurrency = CurrencyCatalog.find("TRY"),
            customCurrencies = emptyList(),
            netWorthBaseMinor = 950_00L,
            totalIncomeMinor = 0L,
            totalExpenseMinor = 50_00L,
            accounts = listOf(archivedAcc),
            expenseBreakdown = breakdown,
            transactions = txs,
            labels = PdfLabels(),
            locale = Locale.US
        )
        assertTrue(archivedLines.none { it.contains("--- Accounts ---") })
        assertTrue(archivedLines.any { it.contains("Split (1)") && it.contains("-") })

        // Verify expanded transliterations
        assertEquals("TRY 100", PdfReportGenerator.sanitizeTextForPdf("₺100"))
        assertEquals("10 EGP 20 JOD BTC 1", PdfReportGenerator.sanitizeTextForPdf("10 ج.م 20 د.أ ₿1"))
        val wrapped = PdfReportGenerator.wrapLine("a ".repeat(100), 86)
        assertTrue(wrapped.size >= 2 && wrapped.all { it.length <= 86 })

        val out = ByteArrayOutputStream()
        PdfReportGenerator.generateReport(
            output = out,
            period = period,
            baseCurrency = CurrencyCatalog.find("TRY"),
            customCurrencies = emptyList(),
            netWorthBaseMinor = 950_00L,
            totalIncomeMinor = 0L,
            totalExpenseMinor = 50_00L,
            accounts = listOf(db.accountDao().getById(cashId)!!),
            expenseBreakdown = breakdown,
            transactions = txs
        )
        val bytes = out.toByteArray()
        val pdfText = String(bytes, Charsets.ISO_8859_1)
        // Strictly one %PDF- header (no double-write fallback!)
        assertEquals(0, pdfText.indexOf("%PDF-1.4"))
        assertEquals(-1, pdfText.indexOf("%PDF-", startIndex = 5))
        assertTrue(pdfText.trimEnd().endsWith("%%EOF"))
        assertTrue(pdfText.contains("TRY"))

        // Verify BT/ET balance and exact xref byte offsets
        val btCount = Regex("\\bBT\\b").findAll(pdfText).count()
        val etCount = Regex("\\bET\\b").findAll(pdfText).count()
        assertEquals(btCount, etCount)

        val xrefIdx = pdfText.indexOf("xref\n")
        assertTrue(xrefIdx > 0)
        val xrefLines = pdfText.substring(xrefIdx).lines()
        assertEquals("0000000000 65535 f ", xrefLines[2])
        val entries = xrefLines.drop(3).takeWhile { it.endsWith(" n ") }
        assertTrue(entries.size >= 5)
        entries.forEachIndexed { idx, line ->
            val offset = line.substring(0, 10).toInt()
            val expectedPrefix = "${idx + 1} 0 obj"
            val actual = String(bytes, offset, expectedPrefix.length, Charsets.US_ASCII)
            assertEquals("xref offset mismatch for obj ${idx + 1}", expectedPrefix, actual)
        }
    }

    // --- Ledger Integrity, Debt Sync, Cascades & Receipts (C6, C7, C8, M9, M10, M11, M12, M13) ---

    @Test
    fun ledgerEnforcesTransferSplitEditAndDebtInvariantsAndPostCommitReceipts() = runTest {
        val accA = ledger.saveAccount(AccountEntity(name = "A", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val accB = ledger.saveAccount(AccountEntity(name = "B", currencyCode = "USD", initialBalanceMinor = 100_00L))
        val eurAcc = ledger.saveAccount(AccountEntity(name = "EUR", currencyCode = "EUR", initialBalanceMinor = 500_00L))
        val foodId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))

        suspend fun assertThrows(block: suspend () -> Unit) {
            try {
                block()
                fail("Expected exception")
            } catch (_: IllegalArgumentException) {
            } catch (_: IllegalStateException) {
            } catch (_: ArithmeticException) {
            }
        }

        // Invalid amounts & transfers
        assertThrows { ledger.saveTransaction(TransactionEntity(type = TransactionType.EXPENSE, accountId = accA, amountMinor = 0L)) }
        assertThrows { ledger.saveTransaction(TransactionEntity(type = TransactionType.EXPENSE, accountId = accA, amountMinor = -50L)) }
        assertThrows { ledger.saveTransaction(TransactionEntity(type = TransactionType.ADJUSTMENT, accountId = accA, amountMinor = Long.MIN_VALUE)) }
        assertThrows { ledger.saveTransaction(TransactionEntity(type = TransactionType.TRANSFER, accountId = accA, toAccountId = null, amountMinor = 10_00L)) }
        assertThrows { ledger.saveTransaction(TransactionEntity(type = TransactionType.TRANSFER, accountId = accA, toAccountId = accA, amountMinor = 10_00L)) }
        assertThrows { ledger.saveTransaction(TransactionEntity(type = TransactionType.TRANSFER, accountId = accA, toAccountId = accB, amountMinor = 10_00L, toAmountMinor = -1L)) }
        // Split sum overflow & negative split
        assertThrows {
            ledger.saveTransaction(
                TransactionEntity(type = TransactionType.EXPENSE, accountId = accA, amountMinor = 1L, isSplit = true),
                splitItems = listOf(
                    SplitItemEntity(transactionId = 0L, categoryId = foodId, amountMinor = Long.MAX_VALUE),
                    SplitItemEntity(transactionId = 0L, categoryId = foodId, amountMinor = 1L)
                )
            )
        }
        // Phantom update (id != 0 missing row)
        assertThrows {
            ledger.saveTransaction(TransactionEntity(id = 9999L, type = TransactionType.EXPENSE, accountId = accA, amountMinor = 50_00L))
        }
        assertEquals(500_00L, db.accountDao().getById(accA)!!.currentBalanceMinor)

        // Post-commit receipt lifecycle
        val receiptsDir = File(context.filesDir, "receipts").apply { mkdirs() }
        val r1 = File(receiptsDir, "receipt_1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val r2 = File(receiptsDir, "receipt_2.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val txId = ledger.saveTransaction(
            TransactionEntity(type = TransactionType.EXPENSE, accountId = accA, amountMinor = 25_00L, currencyCode = "USD", receiptPath = r1.absolutePath)
        )
        // Failed edit must NOT delete r1!
        assertThrows {
            ledger.saveTransaction(
                TransactionEntity(id = txId, type = TransactionType.EXPENSE, accountId = accA, amountMinor = -10L, currencyCode = "USD", receiptPath = r2.absolutePath)
            )
        }
        assertTrue("r1 must survive failed DB transaction", r1.exists())
        // Successful replace deletes r1 post-commit
        ledger.saveTransaction(
            TransactionEntity(id = txId, type = TransactionType.EXPENSE, accountId = accA, amountMinor = 30_00L, currencyCode = "USD", receiptPath = r2.absolutePath)
        )
        assertFalse("r1 should be deleted after successful replace", r1.exists())
        assertTrue(r2.exists())

        // Path traversal guard & export pruning
        assertFalse(receiptStorage.isSafeReceiptPath("${receiptsDir.absolutePath}/../secret.txt"))
        assertNull(receiptStorage.loadBitmap("${receiptsDir.absolutePath}/../secret.txt"))
        val exportsDir = File(context.cacheDir, "exports_test").apply { mkdirs() }
        val oldPdf = File(exportsDir, "old.pdf").apply { writeText("old"); setLastModified(1_000L) }
        val newPdf = File(exportsDir, "new.pdf").apply { writeText("new"); setLastModified(100_000_000L) }
        assertEquals(1, ReceiptStorage.pruneOldExports(exportsDir, maxAgeMillis = 10_000L, nowMillis = 100_005_000L))
        assertFalse(oldPdf.exists())
        assertTrue(newPdf.exists())

        // Debt-linked transaction edit lock & sync (same currency + cross currency)
        finance.saveExchangeRate("USD", "EUR", BigDecimal("0.90"))
        val personId = ledger.savePerson(PersonEntity(name = "Lina", currencyCode = "USD"))
        val entryId = ledger.recordPersonEntry(personId, DebtDirection.THEY_OWE, 100_00L, "USD", note = "Trip", moveMoney = true, accountId = eurAcc)
        val entry = db.personDao().getEntryById(entryId)!!
        val debtTx = db.transactionDao().getById(entry.transactionId!!)!!
        // Cannot change type from DEBT_OUT to EXPENSE
        assertThrows { ledger.saveTransaction(debtTx.copy(type = TransactionType.EXPENSE)) }
        // Cross-currency amount edit €90 -> €180 scales person entry $100 -> $200
        val r3 = File(receiptsDir, "receipt_3.jpg").apply { writeBytes(byteArrayOf(7)) }
        ledger.saveTransaction(debtTx.copy(amountMinor = 180_00L, note = "Trip updated", receiptPath = r3.absolutePath))
        val syncedEntry = db.personDao().getEntryById(entryId)!!
        assertEquals(200_00L, syncedEntry.amountMinor)
        assertEquals("USD", syncedEntry.currencyCode)
        assertEquals("Trip updated", syncedEntry.note)
        assertEquals(320_00L, db.accountDao().getById(eurAcc)!!.currentBalanceMinor)

        // deletePerson cleans up linked receipts post-commit
        assertEquals(1, ledger.getPersonDeleteImpact(personId))
        ledger.deletePerson(db.personDao().getPersonById(personId)!!)
        assertFalse("r3 should be deleted when person deleted", r3.exists())
        assertEquals(500_00L, db.accountDao().getById(eurAcc)!!.currentBalanceMinor)

        // deleteAccount cleans up linked recurring rules and reports impact counts
        finance.saveRecurringRule(
            RecurringRuleEntity(title = "T", type = TransactionType.TRANSFER, accountId = accA, toAccountId = accB, amountMinor = 10_00L, currencyCode = "USD", nextDueMillis = 1L)
        )
        val impact = ledger.getAccountDeleteImpact(accA)
        assertEquals(1, impact.transactionCount)
        assertEquals(1, impact.recurringRuleCount)
        ledger.deleteAccount(accA)
        assertEquals(0, db.recurringRuleDao().getAllRules().size)
        assertFalse("r2 should be deleted when account deleted", r2.exists())
    }

    // --- Recurring Concurrency & Anchoring (C4, C10) ---

    @Test
    fun recurringRulesAreConcurrentSafeAnchoredOnNextDueAndDeactivateMissingAccounts() = runTest {
        val accId = ledger.saveAccount(AccountEntity(name = "Main", currencyCode = "USD", initialBalanceMinor = 1000_00L))
        val zone = ZoneId.systemDefault()
        val createdOn10th = LocalDate.of(2026, 1, 10).atStartOfDay(zone).toInstant().toEpochMilli()
        val dueOn25th = LocalDate.of(2026, 1, 25).atStartOfDay(zone).toInstant().toEpochMilli()

        // Concurrent auto-post calls must post only ONCE
        val autoId = finance.saveRecurringRule(
            RecurringRuleEntity(
                title = "Hosting",
                type = TransactionType.EXPENSE,
                accountId = accId,
                amountMinor = 10_00L,
                currencyCode = "USD",
                frequency = RecurrenceFrequency.MONTHLY,
                nextDueMillis = dueOn25th,
                autoPost = true,
                createdAt = createdOn10th
            )
        )
        val runNow = LocalDate.of(2026, 1, 26).atStartOfDay(zone).toInstant().toEpochMilli()
        val results = (1..5).map { async { finance.processDueRecurringRules(runNow) } }.awaitAll()
        assertEquals(1, results.sumOf { it.autoPostedCount })
        val afterAuto = db.recurringRuleDao().getById(autoId)!!
        assertEquals(LocalDate.of(2026, 2, 25), Instant.ofEpochMilli(afterAuto.nextDueMillis).atZone(zone).toLocalDate())

        // Remind-to-confirm rule: double confirm & skip return true once, false thereafter, anchored on 25th (NOT 10th!)
        val remindId = finance.saveRecurringRule(
            RecurringRuleEntity(
                title = "Gym",
                type = TransactionType.EXPENSE,
                accountId = accId,
                amountMinor = 20_00L,
                currencyCode = "USD",
                frequency = RecurrenceFrequency.MONTHLY,
                nextDueMillis = dueOn25th,
                autoPost = false,
                createdAt = createdOn10th
            )
        )
        finance.processDueRecurringRules(runNow)
        val confirms = (1..4).map { async { finance.confirmPendingRecurringRule(remindId, runNow) } }.awaitAll()
        assertEquals(1, confirms.count { it })
        assertEquals(LocalDate.of(2026, 2, 25), Instant.ofEpochMilli(db.recurringRuleDao().getById(remindId)!!.nextDueMillis).atZone(zone).toLocalDate())

        // Skip anchors on nextDueMillis (Feb 25 -> Mar 25)
        val febRun = LocalDate.of(2026, 2, 26).atStartOfDay(zone).toInstant().toEpochMilli()
        finance.processDueRecurringRules(febRun)
        assertTrue(finance.skipPendingRecurringRule(remindId, febRun))
        assertFalse(finance.skipPendingRecurringRule(remindId, febRun))
        assertEquals(LocalDate.of(2026, 3, 25), Instant.ofEpochMilli(db.recurringRuleDao().getById(remindId)!!.nextDueMillis).atZone(zone).toLocalDate())

        // Orphan rule pointing at missing account is cleanly deactivated
        val orphanId = db.recurringRuleDao().insert(
            RecurringRuleEntity(title = "Ghost", type = TransactionType.EXPENSE, accountId = 999L, amountMinor = 5_00L, currencyCode = "USD", nextDueMillis = dueOn25th, autoPost = true)
        )
        finance.processDueRecurringRules(runNow)
        assertFalse(db.recurringRuleDao().getById(orphanId)!!.isActive)
        // Balance: 1000 - 10 (Jan auto) - 20 (Jan confirmed) - 10 (Feb auto) = 960
        assertEquals(960_00L, db.accountDao().getById(accId)!!.currentBalanceMinor)
    }

    // --- Budgets, Categories, Metrics & Localized Breakdown/Trends (M11, M12, M13, m4, m6, m10) ---

    @Test
    fun categoryDeleteClearsRecurringBudgetsDedupeOnSwitchAndZeroLimitIsExceeded() = runTest {
        val accId = ledger.saveAccount(AccountEntity(name = "Main", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val catId = finance.saveCategory(CategoryEntity(name = "Utilities", kind = CategoryKind.EXPENSE))
        val subId = finance.saveCategory(CategoryEntity(name = "Power", kind = CategoryKind.EXPENSE, parentId = catId))
        val overallId = finance.saveBudget(BudgetEntity(name = "Overall", categoryId = null, limitMinor = 200_00L, currencyCode = "USD"))
        val catBudgetId = finance.saveBudget(BudgetEntity(name = "Util", categoryId = catId, limitMinor = 100_00L, currencyCode = "USD"))
        finance.saveRecurringRule(
            RecurringRuleEntity(title = "Bill", type = TransactionType.EXPENSE, accountId = accId, categoryId = catId, subcategoryId = subId, amountMinor = 10_00L, currencyCode = "USD", nextDueMillis = 9999999999999L)
        )
        ledger.saveTransaction(TransactionEntity(type = TransactionType.EXPENSE, accountId = accId, categoryId = catId, subcategoryId = subId, amountMinor = 15_00L, currencyCode = "USD"))

        // Switching category budget to Overall must dedupe with existing overall budget
        val switchedId = finance.saveBudget(
            BudgetEntity(id = catBudgetId, name = "New Overall", categoryId = null, limitMinor = 300_00L, currencyCode = "USD")
        )
        assertEquals(overallId, switchedId)
        assertEquals(1, db.budgetDao().getAllBudgets().size)

        // Category delete clears recurring_rules refs and reports accurate impact
        finance.saveBudget(BudgetEntity(name = "Util2", categoryId = catId, limitMinor = 50_00L, currencyCode = "USD"))
        val catImpact = finance.getCategoryDeleteImpact(catId)
        assertEquals(1, catImpact.subcategoryCount)
        assertEquals(1, catImpact.transactionCount)
        assertEquals(1, catImpact.budgetCount)
        assertEquals(1, catImpact.recurringRuleCount)
        finance.deleteCategory(db.categoryDao().getById(catId)!!)
        val rule = db.recurringRuleDao().getAllRules().single()
        assertNull(rule.categoryId)
        assertNull(rule.subcategoryId)

        // Rollover clamping effectiveLimit to 0 with spent > 0 -> progressFraction = 1f, isExceeded = true, missingRateCurrencies populated
        val today = LocalDate.of(2026, 9, 15)
        val cur = PeriodCalculator.currentPeriod(PeriodType.MONTH, today)
        val prev = PeriodCalculator.shift(cur, -1L)
        val sypAccId = ledger.saveAccount(AccountEntity(name = "SypCash", currencyCode = "SYP", initialBalanceMinor = 0L))
        ledger.saveTransaction(TransactionEntity(type = TransactionType.EXPENSE, accountId = accId, amountMinor = 500_00L, currencyCode = "USD", timestamp = prev.startEpochMillis() + 10_000L))
        ledger.saveTransaction(TransactionEntity(type = TransactionType.EXPENSE, accountId = accId, amountMinor = 10_00L, currencyCode = "USD", timestamp = cur.startEpochMillis() + 10_000L))
        ledger.saveTransaction(TransactionEntity(type = TransactionType.EXPENSE, accountId = sypAccId, amountMinor = 50_000L, currencyCode = "SYP", timestamp = cur.startEpochMillis() + 20_000L))
        val prog = finance.computeBudgetProgressList(
            budgets = listOf(BudgetEntity(id = overallId, name = "Overall", categoryId = null, limitMinor = 100_00L, currencyCode = "USD", rolloverEnabled = true)),
            transactions = finance.observeAllTransactionsWithDetails().first(),
            categories = emptyList(),
            rates = emptyMap(),
            customCurrencies = emptyList(),
            baseCurrency = "USD",
            monthStartDay = 1,
            today = today
        ).single()
        assertEquals(0L, prog.effectiveLimitMinor)
        assertEquals(1f, prog.progressFraction)
        assertTrue(prog.isExceeded)
        assertFalse(prog.isWarning)
        assertEquals(listOf("SYP"), prog.missingRateCurrencies)

        // Mismatched currency in person_entries is excluded from person's balance (m10)
        val pId = ledger.savePerson(PersonEntity(name = "Rami", currencyCode = "USD"))
        db.personDao().insertEntry(PersonEntryEntity(personId = pId, direction = DebtDirection.THEY_OWE, amountMinor = 50_00L, currencyCode = "USD"))
        db.personDao().insertEntry(PersonEntryEntity(personId = pId, direction = DebtDirection.THEY_OWE, amountMinor = 999_999L, currencyCode = "SYP"))
        assertEquals(50_00L, finance.observePersonsWithBalance().first().single().netBalanceMinor)

        // Localized Uncategorized & 6-month trends
        val breakdown = finance.computeCategoryBreakdown(
            finance.observeAllTransactionsWithDetails().first(),
            emptyList(),
            CategoryKind.EXPENSE,
            cur,
            "USD",
            emptyMap(),
            emptyList(),
            uncategorizedLabel = "غير مصنّف"
        )
        assertEquals("غير مصنّف", breakdown.single().category.name)
        val trendsAr = finance.computeSixMonthTrends(
            emptyList(), "USD", emptyMap(), emptyList(), 1, today, Locale.forLanguageTag("ar")
        )
        assertEquals(6, trendsAr.size)
        assertTrue(trendsAr.none { it.label == "Sep" })
    }

    // --- Checked Math, FX, Calculator, Period & AppPreferences (M1, M14, M15, m7, m8) ---

    @Test
    fun checkedMathFxParsingCalculatorPeriodAndPinLockout() = runTest {
        // Checked math overflow / Long.MIN_VALUE
        try {
            MoneyMath.safeNegate(Long.MIN_VALUE)
            fail("Expected ArithmeticException")
        } catch (_: ArithmeticException) {
        }
        try {
            MoneyMath.safeAdd(Long.MAX_VALUE, 1L)
            fail("Expected ArithmeticException")
        } catch (_: ArithmeticException) {
        }
        try {
            MoneyMath.safeSum(listOf(Long.MAX_VALUE / 2 + 10L, Long.MAX_VALUE / 2 + 10L))
            fail("Expected ArithmeticException")
        } catch (_: ArithmeticException) {
        }

        // Parsing hardening (M14)
        assertNull(MoneyMath.parseToMinorUnits("1e9999999", 2))
        assertNull(MoneyMath.parseToMinorUnits("1.2.3", 2))
        assertNull(MoneyMath.parseToMinorUnits("1".repeat(33), 2))
        assertEquals(-1250L, MoneyMath.parseToMinorUnits("\u221212.50", 2))
        assertEquals(12345678L, MoneyMath.parseToMinorUnits("12.345.678", 0))
        assertEquals(12550L, MoneyMath.parseToMinorUnits("۱۲۵٫۵۰", 2))
        assertEquals(0, MoneyMath.parseExchangeRate("0,925")!!.compareTo(BigDecimal("0.925")))
        assertEquals(0, MoneyMath.parseExchangeRate("13,000")!!.compareTo(BigDecimal("13000")))
        assertEquals(0, MoneyMath.parseExchangeRate("١٬٢٥٠٫٥")!!.compareTo(BigDecimal("1250.5")))
        assertNull(MoneyMath.parseExchangeRate("1e5"))
        assertNull(MoneyMath.parseExchangeRate("-2.5"))
        assertNull(MoneyMath.parseExchangeRate("0"))

        // High-precision inverse + cycle-safe BFS multi-hop FX
        val extremeRates = mapOf(("AAA" to "BBB") to BigDecimal("1000000000000000"))
        val inv = MoneyMath.resolveRateOrNull("BBB", "AAA", extremeRates, "USD")
        assertNotNull(inv)
        assertTrue(inv!! > BigDecimal.ZERO)

        val graphRates = mapOf(
            ("AAA" to "BBB") to BigDecimal("2"),
            ("BBB" to "AAA") to BigDecimal("0.5"),
            ("BBB" to "CCC") to BigDecimal("3"),
            ("CCC" to "DDD") to BigDecimal("4")
        )
        val hopRate = MoneyMath.resolveRateOrNull("AAA", "DDD", graphRates, "USD")
        assertEquals(0, hopRate!!.compareTo(BigDecimal("24")))
        assertNull(MoneyMath.resolveRateOrNull("AAA", "ZZZ", graphRates, "USD"))

        // Bidi isolate & locale-aware formatting (m8)
        val usd = CurrencyCatalog.find("USD")
        val bidi = MoneyMath.formatBidi(-1250L, usd, locale = Locale.US)
        assertTrue(bidi.startsWith("\u2066") && bidi.endsWith("\u2069"))
        assertTrue(MoneyMath.format(1250L, usd, locale = Locale.GERMANY).contains("12,50"))

        // CalculatorEngine (M15)
        var longExpr = ""
        repeat(80) { longExpr = CalculatorEngine.appendDigit(longExpr, '1') }
        assertEquals(CalculatorEngine.MAX_EXPRESSION_LENGTH, longExpr.length)
        assertEquals("200+", CalculatorEngine.applyPercent("200+", 2))
        assertNull(CalculatorEngine.evaluate("10+"))
        assertNull(CalculatorEngine.evaluate("-"))
        assertTrue(CalculatorEngine.hasTrailingOperator("10+"))
        assertTrue(CalculatorEngine.isDivisionByZero("10÷0"))
        assertFalse(CalculatorEngine.isDivisionByZero("10+"))
        assertEquals(
            0,
            CalculatorEngine.evaluate("999999999999999999999×999999999999999999999")!!
                .compareTo(BigDecimal("9.99999999999999999998E+41"))
        )

        // PeriodCalculator (m7)
        val allPeriod = PeriodCalculator.currentPeriod(PeriodType.ALL)
        assertTrue(allPeriod.startDate.isBefore(LocalDate.of(1950, 1, 1)))
        assertTrue(allPeriod.endDate.isAfter(LocalDate.of(2500, 1, 1)))
        val shiftedYear = PeriodCalculator.shift(PeriodCalculator.currentPeriod(PeriodType.YEAR, LocalDate.of(2026, 1, 1)), 100_000L)
        assertEquals(12026, shiftedYear.startDate.year)
        val payday = PeriodCalculator.currentPeriod(PeriodType.MONTH, LocalDate.of(2026, 12, 26), monthStartDay = 25)
        assertTrue(payday.formatLabel(Locale.US).contains("2026") && payday.formatLabel(Locale.US).contains("2027"))
        assertEquals(Long.MAX_VALUE / 10L, PeriodCalculator.safeToSpendPerDayMinor(Long.MAX_VALUE, 0L, PeriodCalculator.currentPeriod(PeriodType.DAY, LocalDate.of(2026, 1, 1)), LocalDate.of(2026, 1, 1)).let { it / 10L })

        // AppPreferences PIN lockout curve
        assertEquals(0L, AppPreferences.computeLockoutUntilMillis(4, 1_000L))
        assertEquals(31_000L, AppPreferences.computeLockoutUntilMillis(5, 1_000L))
        assertEquals(61_000L, AppPreferences.computeLockoutUntilMillis(6, 1_000L))
        assertEquals(301_000L, AppPreferences.computeLockoutUntilMillis(10, 1_000L))
        val prefs = AppPreferences(context)
        prefs.setPin("hash", "salt", 4)
        var lastLockout = 0L
        repeat(5) {
            lastLockout = prefs.recordFailedPinAttempt(nowMillis = 10_000L).second
        }
        assertEquals(40_000L, lastLockout)
        assertTrue(prefs.preferencesFlow.first().isPinLockedOut(20_000L))
        prefs.resetPinLockout()
        assertEquals(0, prefs.preferencesFlow.first().pinFailedAttempts)
        assertEquals(0L, prefs.preferencesFlow.first().pinLockoutUntilMillis)

        // PinHasher sanity
        val rec = PinHasher.hashPin("1357")
        assertTrue(PinHasher.verifyPin("1357", rec.hashBase64, rec.saltBase64))
    }

    // --- Workers & Widgets (M17, M18) ---

    @Test
    fun recurringWorkerLocalizationNonCollidingIdsAndWidgetsSafeWithoutOpenMoneyApp() = runTest {
        val worker = TestListenableWorkerBuilder<RecurringTransactionWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())

        val rc1 = RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_RECURRING, 1L)
        val rc2 = RecurringTransactionWorker.requestCodeFor(RecurringTransactionWorker.TAG_CARD_DUE, 1L)
        assertNotEquals(rc1, rc2)

        // Arabic 6-form plural resolves cleanly
        val arConfig = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag("ar")) }
        val arContext = context.createConfigurationContext(arConfig)
        val twoDays = arContext.resources.getQuantityString(R.plurals.notif_card_due_in_days_title, 2, "Visa", 2)
        assertTrue(twoDays.contains("يومين"))
        assertTrue(arContext.getString(R.string.widget_action_expense).contains("مصروف"))

        // BalanceSummaryWidget returns cleanly when Application is plain android.app.Application
        val dummyGlanceId = object : androidx.glance.GlanceId {}
        BalanceSummaryWidget().provideGlance(context, dummyGlanceId)

        // QuickAddWidget must NOT swallow Glance's provideContent ContentReceiver contract error
        try {
            QuickAddWidget().provideGlance(context, dummyGlanceId)
            fail("Expected IllegalStateException from provideContent without ContentReceiver")
        } catch (_: IllegalStateException) {
            // Expected
        }
    }
}
