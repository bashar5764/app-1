package io.openmoney.app.data.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import io.openmoney.app.core.security.CryptoBackup
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.repository.LedgerRepository
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.FileInputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class RestoreSummary(
    val accountsRestored: Int,
    val categoriesRestored: Int,
    val transactionsRestored: Int
)

class BackupManager(
    private val context: Context,
    private val db: OpenMoneyDatabase,
    private val ledger: LedgerRepository
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun createSnapshot(): BackupSnapshot {
        return BackupSnapshot(
            accounts = db.accountDao().getAllAccounts().map { AccountBackup.from(it) },
            categories = db.categoryDao().getAllCategories().map { CategoryBackup.from(it) },
            tags = db.tagDao().getAllTags().map { TagBackup.from(it) },
            transactions = db.transactionDao().getAllTransactions().map { TransactionBackup.from(it) },
            splitItems = db.transactionDao().getAllSplitItems().map { SplitItemBackup.from(it) },
            transactionTags = db.transactionDao().getAllTransactionTags().map { TransactionTagBackup.from(it) },
            budgets = db.budgetDao().getAllBudgets().map { BudgetBackup.from(it) },
            recurringRules = db.recurringRuleDao().getAllRules().map { RecurringRuleBackup.from(it) },
            exchangeRates = db.currencyDao().getAllExchangeRates().map { ExchangeRateBackup.from(it) },
            customCurrencies = db.currencyDao().getAllCustomCurrencies().map { CustomCurrencyBackup.from(it) },
            persons = db.personDao().getAllPersons().map { PersonBackup.from(it) },
            personEntries = db.personDao().getAllEntries().map { PersonEntryBackup.from(it) }
        )
    }

    suspend fun exportJsonString(): String = json.encodeToString(createSnapshot())

    suspend fun exportEncryptedBytes(password: String): ByteArray {
        val raw = exportJsonString().toByteArray(Charsets.UTF_8)
        return CryptoBackup.encrypt(raw, password)
    }

    suspend fun restoreFromJsonString(jsonContent: String): RestoreSummary {
        val snapshot = json.decodeFromString<BackupSnapshot>(jsonContent)
        db.withTransaction {
            db.transactionDao().deleteAllTransactionTags()
            db.transactionDao().deleteAllSplitItems()
            db.personDao().deleteAllEntries()
            db.personDao().deleteAllPersons()
            db.transactionDao().deleteAll()
            db.budgetDao().deleteAll()
            db.recurringRuleDao().deleteAll()
            db.tagDao().deleteAll()
            db.categoryDao().deleteAll()
            db.accountDao().deleteAll()
            db.currencyDao().deleteAllExchangeRates()
            db.currencyDao().deleteAllCustomCurrencies()

            db.currencyDao().insertAllCustomCurrencies(snapshot.customCurrencies.map { it.toEntity() })
            db.currencyDao().insertAllExchangeRates(snapshot.exchangeRates.map { it.toEntity() })
            db.accountDao().insertAll(snapshot.accounts.map { it.toEntity() })
            db.categoryDao().insertAll(snapshot.categories.map { it.toEntity() })
            db.tagDao().insertAll(snapshot.tags.map { it.toEntity() })
            db.transactionDao().insertAll(snapshot.transactions.map { it.toEntity() })
            db.transactionDao().insertSplitItems(snapshot.splitItems.map { it.toEntity() })
            db.transactionDao().insertTransactionTags(snapshot.transactionTags.map { it.toEntity() })
            db.budgetDao().insertAll(snapshot.budgets.map { it.toEntity() })
            db.recurringRuleDao().insertAll(snapshot.recurringRules.map { it.toEntity() })
            db.personDao().insertAllPersons(snapshot.persons.map { it.toEntity() })
            db.personDao().insertAllEntries(snapshot.personEntries.map { it.toEntity() })
        }
        // Guarantee strict balance integrity after restore
        ledger.recalculateBalances()
        return RestoreSummary(
            accountsRestored = snapshot.accounts.size,
            categoriesRestored = snapshot.categories.size,
            transactionsRestored = snapshot.transactions.size
        )
    }

    suspend fun restoreFromEncryptedBytes(payload: ByteArray, password: String): RestoreSummary {
        val decrypted = CryptoBackup.decrypt(payload, password)
        return restoreFromJsonString(decrypted.toString(Charsets.UTF_8))
    }

    /**
     * Flushes SQLite WAL checkpoint and copies the raw database file to [output].
     */
    fun exportRawSqlite(output: OutputStream): Boolean {
        return runCatching {
            val writableDb = db.openHelper.writableDatabase
            writableDb.query(SimpleSQLiteQuery("PRAGMA wal_checkpoint(FULL)")).use { it.moveToFirst() }
            val dbFile = context.getDatabasePath(OpenMoneyDatabase.DATABASE_NAME)
            FileInputStream(dbFile).use { input ->
                input.copyTo(output)
            }
            output.flush()
            true
        }.getOrDefault(false)
    }

    /**
     * Writes an automatic scheduled JSON backup to the user-selected SAF directory
     * and prunes older auto-backups beyond [retentionCount].
     */
    suspend fun runAutoBackupToFolder(treeUri: Uri, retentionCount: Int): Boolean {
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return false
        if (!dir.exists() || !dir.canWrite()) return false

        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val fileName = "openmoney_auto_$stamp.json"
        val jsonBytes = exportJsonString().toByteArray(Charsets.UTF_8)

        val target = dir.createFile("application/json", fileName) ?: return false
        context.contentResolver.openOutputStream(target.uri)?.use { out ->
            out.write(jsonBytes)
            out.flush()
        } ?: return false

        // Enforce retention policy (keep newest N backups)
        val autoFiles = dir.listFiles()
            .filter { it.isFile && (it.name?.startsWith("openmoney_auto_") == true) }
            .sortedByDescending { it.name.orEmpty() }
        val keep = retentionCount.coerceAtLeast(1)
        if (autoFiles.size > keep) {
            autoFiles.drop(keep).forEach { old -> runCatching { old.delete() } }
        }
        return true
    }
}
