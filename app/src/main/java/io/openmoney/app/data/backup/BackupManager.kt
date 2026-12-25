package io.openmoney.app.data.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import io.openmoney.app.BuildConfig
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.security.CryptoBackup
import io.openmoney.app.data.local.AccountType
import io.openmoney.app.data.local.BudgetPeriod
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.LedgerRepository
import io.openmoney.app.data.repository.ReceiptStorage
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import javax.crypto.AEADBadTagException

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
            appVersion = BuildConfig.VERSION_NAME,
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
        if (jsonContent.length > MAX_BACKUP_FILE_BYTES ||
            utf8ByteLengthExceeds(jsonContent, MAX_BACKUP_FILE_BYTES)
        ) {
            throw BackupRestoreException(
                BackupError.FILE_TOO_LARGE,
                "Backup exceeds maximum supported size of ${MAX_BACKUP_FILE_BYTES / (1024 * 1024)} MB"
            )
        }

        val rootElement = try {
            json.parseToJsonElement(jsonContent)
        } catch (e: Exception) {
            throw BackupRestoreException(BackupError.INVALID_FORMAT, "Invalid JSON backup format", e)
        }
        val rootObj = rootElement as? JsonObject
            ?: throw BackupRestoreException(BackupError.INVALID_FORMAT, "Backup root must be a JSON object")

        val schemaPrimitive = rootObj["schemaVersion"] as? JsonPrimitive
            ?: throw BackupRestoreException(BackupError.INVALID_FORMAT, "Missing required schemaVersion field")
        if (schemaPrimitive.isString) {
            throw BackupRestoreException(BackupError.INVALID_FORMAT, "schemaVersion must be an integer")
        }
        val schemaVersion = schemaPrimitive.intOrNull
            ?: throw BackupRestoreException(BackupError.INVALID_FORMAT, "schemaVersion must be an integer")
        if (schemaPrimitive.content != schemaVersion.toString()) {
            throw BackupRestoreException(BackupError.INVALID_FORMAT, "schemaVersion must be an integer")
        }
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            throw BackupRestoreException(
                BackupError.UNSUPPORTED_VERSION,
                "Unsupported backup schemaVersion: $schemaVersion"
            )
        }

        val hasAnyTableArray = KNOWN_TABLE_KEYS.any { key -> rootObj[key] is JsonArray }
        if (!hasAnyTableArray) {
            throw BackupRestoreException(
                BackupError.INVALID_FORMAT,
                "Backup JSON is missing OpenMoney data tables"
            )
        }
        val hasAllTableArrays = KNOWN_TABLE_KEYS.all { key -> rootObj[key] is JsonArray }
        val hasMetadata = rootObj.containsKey("exportedAtMillis") || rootObj.containsKey("appVersion")

        val snapshot = try {
            json.decodeFromJsonElement<BackupSnapshot>(rootObj)
        } catch (e: SerializationException) {
            throw BackupRestoreException(BackupError.INVALID_FORMAT, "Malformed backup JSON structure", e)
        } catch (e: IllegalArgumentException) {
            throw BackupRestoreException(BackupError.INVALID_FORMAT, "Malformed backup JSON values", e)
        }

        val isEmptySnapshot = snapshot.accounts.isEmpty() &&
            snapshot.categories.isEmpty() &&
            snapshot.tags.isEmpty() &&
            snapshot.transactions.isEmpty() &&
            snapshot.splitItems.isEmpty() &&
            snapshot.transactionTags.isEmpty() &&
            snapshot.budgets.isEmpty() &&
            snapshot.recurringRules.isEmpty() &&
            snapshot.exchangeRates.isEmpty() &&
            snapshot.customCurrencies.isEmpty() &&
            snapshot.persons.isEmpty() &&
            snapshot.personEntries.isEmpty()
        if (isEmptySnapshot && !(hasAllTableArrays && hasMetadata)) {
            throw BackupRestoreException(
                BackupError.INVALID_FORMAT,
                "Incomplete empty backup JSON missing OpenMoney tables"
            )
        }

        val receiptsDir = File(context.filesDir, "receipts")
        val validated = validateAndConvertSnapshot(snapshot, receiptsDir)

        try {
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

                db.currencyDao().insertAllCustomCurrencies(validated.customCurrencies)
                db.currencyDao().insertAllExchangeRates(validated.exchangeRates)
                db.accountDao().insertAll(validated.accounts)
                db.categoryDao().insertAll(validated.categories)
                db.tagDao().insertAll(validated.tags)
                db.transactionDao().insertAll(validated.transactions)
                db.transactionDao().insertSplitItems(validated.splitItems)
                db.transactionDao().insertTransactionTags(validated.transactionTags)
                db.budgetDao().insertAll(validated.budgets)
                db.recurringRuleDao().insertAll(validated.recurringRules)
                db.personDao().insertAllPersons(validated.persons)
                db.personDao().insertAllEntries(validated.personEntries)

                // Guarantee strict balance integrity atomically inside the same DB transaction
                ledger.recalculateBalancesInternal()
            }
        } catch (e: ArithmeticException) {
            throw BackupRestoreException(
                BackupError.CORRUPTED_DATA,
                "Account balance overflow while restoring backup",
                e
            )
        }

        return RestoreSummary(
            accountsRestored = validated.accounts.size,
            categoriesRestored = validated.categories.size,
            transactionsRestored = validated.transactions.size
        )
    }

    suspend fun restoreFromEncryptedBytes(payload: ByteArray, password: String): RestoreSummary {
        if (payload.size > MAX_BACKUP_FILE_BYTES + CryptoBackup.ENVELOPE_OVERHEAD_BYTES) {
            throw BackupRestoreException(
                BackupError.FILE_TOO_LARGE,
                "Encrypted backup exceeds maximum supported size"
            )
        }
        if (password.isEmpty()) {
            throw BackupRestoreException(BackupError.WRONG_PASSWORD, "Backup password must not be empty")
        }
        if (!CryptoBackup.hasEncryptedMagic(payload)) {
            throw BackupRestoreException(BackupError.INVALID_FORMAT, "Not a valid OpenMoney encrypted backup")
        }
        if (!CryptoBackup.isEncryptedBackup(payload)) {
            throw BackupRestoreException(BackupError.UNSUPPORTED_VERSION, "Unsupported encrypted backup version")
        }
        val decrypted = try {
            CryptoBackup.decrypt(payload, password)
        } catch (e: AEADBadTagException) {
            throw BackupRestoreException(BackupError.WRONG_PASSWORD, "Incorrect password or corrupted encrypted backup", e)
        } catch (e: IllegalArgumentException) {
            throw BackupRestoreException(BackupError.INVALID_FORMAT, e.message ?: "Invalid encrypted backup", e)
        } catch (e: Exception) {
            throw BackupRestoreException(BackupError.CORRUPTED_DATA, "Failed to decrypt backup", e)
        }
        val jsonText = try {
            String(decrypted, Charsets.UTF_8)
        } finally {
            decrypted.fill(0)
        }
        return restoreFromJsonString(jsonText)
    }

    /**
     * Produces a consistent SQLite snapshot (via VACUUM INTO on API 30+, falling back to
     * checked PRAGMA wal_checkpoint(TRUNCATE) on API 26-29) and streams it to [output].
     */
    fun exportRawSqlite(output: OutputStream): Boolean {
        val tempSnapshot = File(context.cacheDir, "openmoney_export_${UUID.randomUUID()}.db")
        return try {
            val writableDb = db.openHelper.writableDatabase
            val sourceFile: File = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && tryVacuumInto(writableDb, tempSnapshot)) {
                tempSnapshot
            } else {
                tempSnapshot.delete()
                if (!checkpointTruncateClean(writableDb)) return false
                writableDb.path?.takeIf { it.isNotBlank() && it != ":memory:" }?.let(::File)
                    ?: context.getDatabasePath(db.openHelper.databaseName ?: OpenMoneyDatabase.DATABASE_NAME)
            }
            if (!sourceFile.exists() || sourceFile.length() <= 0L) return false
            FileInputStream(sourceFile).use { input ->
                input.copyTo(output)
            }
            output.flush()
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { if (tempSnapshot.exists()) tempSnapshot.delete() }
        }
    }

    private fun tryVacuumInto(
        writableDb: androidx.sqlite.db.SupportSQLiteDatabase,
        target: File
    ): Boolean {
        return runCatching {
            if (target.exists()) target.delete()
            val escapedPath = target.absolutePath.replace("'", "''")
            writableDb.execSQL("VACUUM INTO '$escapedPath'")
            target.exists() && target.length() > 0L
        }.getOrDefault(false)
    }

    private fun checkpointTruncateClean(writableDb: androidx.sqlite.db.SupportSQLiteDatabase): Boolean {
        repeat(3) { attempt ->
            val busy = writableDb.query(SimpleSQLiteQuery("PRAGMA wal_checkpoint(TRUNCATE)")).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 1
            }
            if (busy == 0) return true
            if (attempt < 2) {
                runCatching { Thread.sleep(50L * (attempt + 1)) }
            }
        }
        return false
    }

    fun hasPersistedWritePermission(treeUri: Uri): Boolean {
        if (treeUri.scheme != "content") return false
        return runCatching {
            context.contentResolver.persistedUriPermissions.any { perm ->
                perm.uri == treeUri && perm.isWritePermission
            }
        }.getOrDefault(false)
    }

    /**
     * Writes an automatic scheduled JSON backup to the user-selected SAF directory
     * and prunes older auto-backups beyond [retentionCount].
     */
    suspend fun runAutoBackupToFolder(treeUri: Uri, retentionCount: Int): Boolean {
        return try {
            if (!hasPersistedWritePermission(treeUri)) return false
            val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return false
            if (!dir.exists() || !dir.canWrite()) return false

            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.US))
            var fileName = "openmoney_auto_$stamp.json"
            var counter = 1
            while (dir.findFile(fileName) != null && counter <= 999) {
                fileName = "openmoney_auto_${stamp}_${counter.toString().padStart(3, '0')}.json"
                counter++
            }
            if (dir.findFile(fileName) != null) {
                fileName = "openmoney_auto_${stamp}_${UUID.randomUUID()}.json"
            }
            val jsonBytes = exportJsonString().toByteArray(Charsets.UTF_8)

            val target = dir.createFile("application/json", fileName) ?: return false
            val writeOk = try {
                val stream = context.contentResolver.openOutputStream(target.uri)
                if (stream == null) {
                    false
                } else {
                    stream.use { out ->
                        out.write(jsonBytes)
                        out.flush()
                    }
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!writeOk) {
                runCatching { target.delete() }
                return false
            }

            // Enforce retention policy (keep newest N OpenMoney auto-backup JSON files)
            val autoFiles = dir.listFiles()
                .filter { file ->
                    val name = file.name
                    file.isFile && name != null && name.startsWith("openmoney_auto_") && name.endsWith(".json")
                }
                .sortedByDescending { it.name.orEmpty() }
            val keep = retentionCount.coerceAtLeast(1)
            if (autoFiles.size > keep) {
                autoFiles.drop(keep).forEach { old -> runCatching { old.delete() } }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private data class ValidatedBackupEntities(
        val customCurrencies: List<io.openmoney.app.data.local.CustomCurrencyEntity>,
        val exchangeRates: List<io.openmoney.app.data.local.ExchangeRateEntity>,
        val accounts: List<io.openmoney.app.data.local.AccountEntity>,
        val categories: List<io.openmoney.app.data.local.CategoryEntity>,
        val tags: List<io.openmoney.app.data.local.TagEntity>,
        val transactions: List<io.openmoney.app.data.local.TransactionEntity>,
        val splitItems: List<io.openmoney.app.data.local.SplitItemEntity>,
        val transactionTags: List<io.openmoney.app.data.local.TransactionTagCrossRef>,
        val budgets: List<io.openmoney.app.data.local.BudgetEntity>,
        val recurringRules: List<io.openmoney.app.data.local.RecurringRuleEntity>,
        val persons: List<io.openmoney.app.data.local.PersonEntity>,
        val personEntries: List<io.openmoney.app.data.local.PersonEntryEntity>
    )

    private fun validateAndConvertSnapshot(
        snapshot: BackupSnapshot,
        receiptsDir: File
    ): ValidatedBackupEntities {
        fun fail(msg: String): Nothing = throw BackupRestoreException(BackupError.CORRUPTED_DATA, msg)
        fun <T : Enum<T>> parseEnum(raw: String, field: String, values: Array<T>): T =
            values.firstOrNull { it.name == raw } ?: fail("Invalid $field value: $raw")

        // Custom currencies
        val currencyCodes = HashSet<String>()
        val customCurrencies = snapshot.customCurrencies.map { c ->
            val code = c.code.trim().uppercase(Locale.ROOT)
            if (code.isEmpty()) fail("Custom currency code must not be blank")
            if (!currencyCodes.add(code)) fail("Duplicate custom currency code: $code")
            if (c.decimals !in 0..8) fail("Invalid decimals for custom currency $code: ${c.decimals}")
            c.copy(code = code).toEntity()
        }

        // Exchange rates
        val ratePairs = HashSet<Pair<String, String>>()
        val exchangeRates = snapshot.exchangeRates.map { r ->
            val from = r.fromCurrency.trim().uppercase(Locale.ROOT)
            val to = r.toCurrency.trim().uppercase(Locale.ROOT)
            if (from.isEmpty() || to.isEmpty() || from == to) fail("Invalid exchange rate pair: $from -> $to")
            if (!ratePairs.add(from to to)) fail("Duplicate exchange rate pair: $from -> $to")
            val parsed = MoneyMath.parseExchangeRate(r.rateDecimal)
                ?: fail("Invalid exchange rate value for $from -> $to: ${r.rateDecimal}")
            r.copy(fromCurrency = from, toCurrency = to, rateDecimal = parsed.toPlainString()).toEntity()
        }

        // Accounts
        val accountIds = HashSet<Long>()
        val accountCurrencyById = HashMap<Long, String>()
        val accounts = snapshot.accounts.map { a ->
            if (a.id <= 0L) fail("Account id must be positive: ${a.id}")
            if (!accountIds.add(a.id)) fail("Duplicate account id: ${a.id}")
            if (a.name.isBlank()) fail("Account ${a.id} has blank name")
            val currencyCode = a.currencyCode.trim().uppercase(Locale.ROOT)
            if (currencyCode.isEmpty()) fail("Account ${a.id} has blank currencyCode")
            if (a.initialBalanceMinor == Long.MIN_VALUE) fail("Account ${a.id} initialBalanceMinor out of bounds")
            if (a.dueDayOfMonth != null && a.dueDayOfMonth !in 1..31) fail("Account ${a.id} has invalid dueDayOfMonth: ${a.dueDayOfMonth}")
            parseEnum(a.type, "AccountType", AccountType.values())
            if (a.debtDirection != null) parseEnum(a.debtDirection, "DebtDirection", DebtDirection.values())
            accountCurrencyById[a.id] = currencyCode
            a.copy(currencyCode = currencyCode).toEntity()
        }

        // Categories (check positive PKs, cycles, and parent/child kind parity)
        val categoryIds = HashSet<Long>()
        val categoryById = HashMap<Long, CategoryBackup>()
        snapshot.categories.forEach { c ->
            if (c.id <= 0L) fail("Category id must be positive: ${c.id}")
            if (!categoryIds.add(c.id)) fail("Duplicate category id: ${c.id}")
            if (c.name.isBlank()) fail("Category ${c.id} has blank name")
            parseEnum(c.kind, "CategoryKind", CategoryKind.values())
            categoryById[c.id] = c
        }
        val categories = snapshot.categories.map { c ->
            val parentId = c.parentId
            if (parentId != null) {
                val parent = categoryById[parentId]
                    ?: fail("Category ${c.id} references invalid parentId: $parentId")
                if (parentId == c.id) fail("Category ${c.id} references invalid parentId: $parentId")
                if (parent.kind != c.kind) {
                    fail("Category ${c.id} (${c.kind}) cannot have parent ${parent.id} of kind ${parent.kind}")
                }
                val visited = HashSet<Long>()
                visited.add(c.id)
                var cursorId: Long? = parentId
                while (cursorId != null) {
                    if (!visited.add(cursorId)) {
                        fail("Category hierarchy contains a cycle involving category ${c.id}")
                    }
                    cursorId = categoryById[cursorId]?.parentId
                }
            }
            c.toEntity()
        }

        // Tags (check positive PKs and NFC + whitespace-normalized unique names)
        val tagIds = HashSet<Long>()
        val tagNamesNormalized = HashSet<String>()
        val tags = snapshot.tags.map { t ->
            if (t.id <= 0L) fail("Tag id must be positive: ${t.id}")
            if (!tagIds.add(t.id)) fail("Duplicate tag id: ${t.id}")
            val trimmed = t.name.trim()
            if (trimmed.isEmpty()) fail("Tag ${t.id} has blank name")
            val normalizedKey = normalizeTagKey(trimmed)
            if (normalizedKey.isEmpty()) fail("Tag ${t.id} has blank name")
            if (!tagNamesNormalized.add(normalizedKey)) {
                fail("Duplicate tag name: ${t.name}")
            }
            t.copy(name = trimmed).toEntity()
        }

        // Persons
        val personIds = HashSet<Long>()
        val persons = snapshot.persons.map { p ->
            if (p.id <= 0L) fail("Person id must be positive: ${p.id}")
            if (!personIds.add(p.id)) fail("Duplicate person id: ${p.id}")
            if (p.name.isBlank()) fail("Person ${p.id} has blank name")
            val currencyCode = p.currencyCode.trim().uppercase(Locale.ROOT)
            if (currencyCode.isEmpty()) fail("Person ${p.id} has blank currencyCode")
            p.copy(currencyCode = currencyCode).toEntity()
        }

        // Transactions (canonicalize safe receiptPath inside receiptsDir, strip unsafe paths)
        val txIds = HashSet<Long>()
        val txById = HashMap<Long, io.openmoney.app.data.local.TransactionEntity>()
        val transactions = snapshot.transactions.map { tx ->
            if (tx.id <= 0L) fail("Transaction id must be positive: ${tx.id}")
            if (!txIds.add(tx.id)) fail("Duplicate transaction id: ${tx.id}")
            val type = parseEnum(tx.type, "TransactionType", TransactionType.values())
            if (tx.accountId !in accountIds) fail("Transaction ${tx.id} references missing accountId: ${tx.accountId}")
            val srcCurrency = tx.currencyCode.trim().uppercase(Locale.ROOT)
            if (srcCurrency.isEmpty()) fail("Transaction ${tx.id} has blank currencyCode")
            if (tx.toAccountId != null && tx.toAccountId !in accountIds) {
                fail("Transaction ${tx.id} references missing toAccountId: ${tx.toAccountId}")
            }
            if (tx.categoryId != null && tx.categoryId !in categoryIds) {
                fail("Transaction ${tx.id} references missing categoryId: ${tx.categoryId}")
            }
            if (tx.subcategoryId != null && tx.subcategoryId !in categoryIds) {
                fail("Transaction ${tx.id} references missing subcategoryId: ${tx.subcategoryId}")
            }
            if (tx.personId != null && tx.personId !in personIds) {
                fail("Transaction ${tx.id} references missing personId: ${tx.personId}")
            }
            val normalizedToCurrency = tx.toCurrencyCode?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            when (type) {
                TransactionType.ADJUSTMENT -> {
                    if (tx.amountMinor == 0L || tx.amountMinor == Long.MIN_VALUE) {
                        fail("Transaction ${tx.id} amountMinor out of bounds")
                    }
                }
                TransactionType.TRANSFER -> {
                    if (tx.amountMinor <= 0L) fail("Transfer ${tx.id} amountMinor must be positive")
                    if (tx.toAccountId == null || tx.toAccountId == tx.accountId) {
                        fail("Transfer ${tx.id} must target a different existing account")
                    }
                    val srcAccCurr = accountCurrencyById[tx.accountId]
                    val dstAccCurr = accountCurrencyById[tx.toAccountId]
                    val destAmt = if (srcAccCurr != null && dstAccCurr != null && srcAccCurr != dstAccCurr) {
                        tx.toAmountMinor ?: fail("Cross-currency transfer ${tx.id} requires destination amount")
                    } else {
                        tx.toAmountMinor ?: tx.amountMinor
                    }
                    if (destAmt <= 0L) fail("Transfer ${tx.id} destination amount must be positive")
                }
                TransactionType.DEBT_OUT, TransactionType.DEBT_IN -> {
                    if (tx.amountMinor <= 0L) fail("Transaction ${tx.id} amountMinor must be positive")
                    if (tx.personId == null) fail("Debt transaction ${tx.id} must reference a personId")
                }
                else -> {
                    if (tx.amountMinor <= 0L) fail("Transaction ${tx.id} amountMinor must be positive")
                }
            }
            val safeReceipt = tx.receiptPath
                ?.takeIf { ReceiptStorage.isSafeReceiptPath(receiptsDir, it) }
                ?.let { runCatching { File(it).canonicalPath }.getOrNull() }
            val entity = tx.copy(
                currencyCode = srcCurrency,
                toCurrencyCode = normalizedToCurrency,
                receiptPath = safeReceipt
            ).toEntity()
            txById[entity.id] = entity
            entity
        }

        // Split items
        val splitIds = HashSet<Long>()
        val splitSumsByTx = HashMap<Long, Long>()
        val splitCountsByTx = HashMap<Long, Int>()
        val splitItems = snapshot.splitItems.map { s ->
            if (s.id <= 0L) fail("Split item id must be positive: ${s.id}")
            if (!splitIds.add(s.id)) fail("Duplicate split item id: ${s.id}")
            val parentTx = txById[s.transactionId]
                ?: fail("Split ${s.id} references missing transactionId: ${s.transactionId}")
            if (!parentTx.isSplit || (parentTx.type != TransactionType.EXPENSE && parentTx.type != TransactionType.INCOME)) {
                fail("Split ${s.id} attached to non-split or unsupported transaction ${s.transactionId} (${parentTx.type})")
            }
            if (s.categoryId != UNCATEGORIZED_CATEGORY_SENTINEL && s.categoryId !in categoryIds) {
                fail("Split ${s.id} references missing categoryId: ${s.categoryId}")
            }
            if (s.subcategoryId != null && s.subcategoryId !in categoryIds) {
                fail("Split ${s.id} references missing subcategoryId: ${s.subcategoryId}")
            }
            if (s.amountMinor <= 0L) fail("Split ${s.id} amountMinor must be positive")
            val prev = splitSumsByTx[s.transactionId] ?: 0L
            splitSumsByTx[s.transactionId] = try {
                MoneyMath.safeAdd(prev, s.amountMinor)
            } catch (e: ArithmeticException) {
                throw BackupRestoreException(BackupError.CORRUPTED_DATA, "Split sum overflow for transaction ${s.transactionId}", e)
            }
            splitCountsByTx[s.transactionId] = (splitCountsByTx[s.transactionId] ?: 0) + 1
            s.toEntity()
        }
        for (tx in transactions) {
            if (tx.isSplit) {
                if (tx.type != TransactionType.EXPENSE && tx.type != TransactionType.INCOME) {
                    fail("Unsupported split transaction type for ${tx.id}: ${tx.type}")
                }
                val splitCount = splitCountsByTx[tx.id] ?: 0
                if (splitCount == 0) {
                    fail("Split transaction ${tx.id} has no split items")
                }
                val splitSum = splitSumsByTx[tx.id] ?: 0L
                if (splitSum != tx.amountMinor) {
                    fail("Split sum ($splitSum) does not match transaction ${tx.id} amountMinor (${tx.amountMinor})")
                }
            }
        }

        // Transaction tags
        val seenTagRefs = HashSet<Pair<Long, Long>>()
        val transactionTags = snapshot.transactionTags.map { ref ->
            if (ref.transactionId !in txIds) fail("TransactionTag references missing transactionId: ${ref.transactionId}")
            if (ref.tagId !in tagIds) fail("TransactionTag references missing tagId: ${ref.tagId}")
            if (!seenTagRefs.add(ref.transactionId to ref.tagId)) {
                fail("Duplicate transactionTag (${ref.transactionId}, ${ref.tagId})")
            }
            ref.toEntity()
        }

        // Budgets (if a legacy v1.0.0/v1.0.1 backup contains >1 active overall budget,
        // keep only the newest id active and deactivate older duplicates without deleting data)
        val budgetIds = HashSet<Long>()
        val rawBudgets = snapshot.budgets.map { b ->
            if (b.id <= 0L) fail("Budget id must be positive: ${b.id}")
            if (!budgetIds.add(b.id)) fail("Duplicate budget id: ${b.id}")
            val currencyCode = b.currencyCode.trim().uppercase(Locale.ROOT)
            if (currencyCode.isEmpty()) fail("Budget ${b.id} has blank currencyCode")
            if (b.categoryId != null && b.categoryId !in categoryIds) {
                fail("Budget ${b.id} references missing categoryId: ${b.categoryId}")
            }
            if (b.limitMinor < 0L) fail("Budget ${b.id} limitMinor must be non-negative")
            parseEnum(b.periodType, "BudgetPeriod", BudgetPeriod.values())
            b.copy(currencyCode = currencyCode).toEntity()
        }
        val activeOverallKeepId = rawBudgets
            .filter { it.isActive && it.categoryId == null }
            .maxByOrNull { it.id }
            ?.id
        val budgets = rawBudgets.map { b ->
            if (b.isActive && b.categoryId == null && activeOverallKeepId != null && b.id != activeOverallKeepId) {
                b.copy(isActive = false)
            } else {
                b
            }
        }

        // Recurring rules
        val ruleIds = HashSet<Long>()
        val recurringRules = snapshot.recurringRules.map { r ->
            if (r.id <= 0L) fail("Recurring rule id must be positive: ${r.id}")
            if (!ruleIds.add(r.id)) fail("Duplicate recurring rule id: ${r.id}")
            val type = parseEnum(r.type, "TransactionType", TransactionType.values())
            if (type == TransactionType.DEBT_OUT || type == TransactionType.DEBT_IN) {
                fail("Recurring rule ${r.id} cannot use debt transaction type: $type")
            }
            parseEnum(r.frequency, "RecurrenceFrequency", RecurrenceFrequency.values())
            val currencyCode = r.currencyCode.trim().uppercase(Locale.ROOT)
            if (currencyCode.isEmpty()) fail("Recurring rule ${r.id} has blank currencyCode")
            if (r.intervalCount < 1) fail("Recurring rule ${r.id} intervalCount must be >= 1")
            if (r.accountId !in accountIds) fail("Recurring rule ${r.id} references missing accountId: ${r.accountId}")
            if (r.toAccountId != null && r.toAccountId !in accountIds) {
                fail("Recurring rule ${r.id} references missing toAccountId: ${r.toAccountId}")
            }
            if (r.categoryId != null && r.categoryId !in categoryIds) {
                fail("Recurring rule ${r.id} references missing categoryId: ${r.categoryId}")
            }
            if (r.subcategoryId != null && r.subcategoryId !in categoryIds) {
                fail("Recurring rule ${r.id} references missing subcategoryId: ${r.subcategoryId}")
            }
            if (type == TransactionType.TRANSFER) {
                if (r.toAccountId == null || r.toAccountId == r.accountId) {
                    fail("Recurring transfer ${r.id} must target a different existing account")
                }
                val srcAccCurr = accountCurrencyById[r.accountId]
                val dstAccCurr = accountCurrencyById[r.toAccountId]
                val destAmt = if (srcAccCurr != null && dstAccCurr != null && srcAccCurr != dstAccCurr) {
                    r.toAmountMinor ?: fail("Cross-currency recurring transfer ${r.id} requires destination amount")
                } else {
                    r.toAmountMinor ?: r.amountMinor
                }
                if (r.amountMinor <= 0L || destAmt <= 0L) {
                    fail("Recurring transfer ${r.id} amounts must be positive")
                }
            } else if (type == TransactionType.ADJUSTMENT) {
                if (r.amountMinor == 0L || r.amountMinor == Long.MIN_VALUE) {
                    fail("Recurring rule ${r.id} amountMinor out of bounds")
                }
            } else if (r.amountMinor <= 0L) {
                fail("Recurring rule ${r.id} amountMinor must be positive")
            }
            r.copy(currencyCode = currencyCode).toEntity()
        }

        // Person entries
        val entryIds = HashSet<Long>()
        val seenEntryTxIds = HashSet<Long>()
        val personEntries = snapshot.personEntries.map { e ->
            if (e.id <= 0L) fail("Person entry id must be positive: ${e.id}")
            if (!entryIds.add(e.id)) fail("Duplicate person entry id: ${e.id}")
            val direction = parseEnum(e.direction, "DebtDirection", DebtDirection.values())
            val currencyCode = e.currencyCode.trim().uppercase(Locale.ROOT)
            if (currencyCode.isEmpty()) fail("Person entry ${e.id} has blank currencyCode")
            if (e.personId !in personIds) fail("Person entry ${e.id} references missing personId: ${e.personId}")
            if (e.amountMinor <= 0L) fail("Person entry ${e.id} amountMinor must be positive")
            if (e.accountId != null && e.accountId !in accountIds) {
                fail("Person entry ${e.id} references missing accountId: ${e.accountId}")
            }
            if (e.transactionId != null) {
                val linkedTx = txById[e.transactionId]
                    ?: fail("Person entry ${e.id} references missing transactionId: ${e.transactionId}")
                if (!seenEntryTxIds.add(e.transactionId)) {
                    fail("Duplicate person entry transactionId: ${e.transactionId}")
                }
                val expectedType = when (direction) {
                    DebtDirection.THEY_OWE -> TransactionType.DEBT_OUT
                    DebtDirection.I_OWE -> TransactionType.DEBT_IN
                }
                if (linkedTx.type != expectedType) {
                    fail("Person entry ${e.id} ($direction) must link to $expectedType transaction, found ${linkedTx.type}")
                }
                if (linkedTx.personId != null && linkedTx.personId != e.personId) {
                    fail("Person entry ${e.id} personId ${e.personId} does not match linked transaction personId ${linkedTx.personId}")
                }
            }
            e.copy(currencyCode = currencyCode).toEntity()
        }

        return ValidatedBackupEntities(
            customCurrencies = customCurrencies,
            exchangeRates = exchangeRates,
            accounts = accounts,
            categories = categories,
            tags = tags,
            transactions = transactions,
            splitItems = splitItems,
            transactionTags = transactionTags,
            budgets = budgets,
            recurringRules = recurringRules,
            persons = persons,
            personEntries = personEntries
        )
    }

    private fun normalizeTagKey(raw: String): String {
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
        return buildString(nfc.length) {
            var lastWasSpace = false
            for (ch in nfc) {
                val isSpace = ch.isWhitespace() || Character.isSpaceChar(ch) || ch == '\u00A0' || ch == '\u202F'
                if (isSpace) {
                    if (isNotEmpty() && !lastWasSpace) {
                        append(' ')
                        lastWasSpace = true
                    }
                } else {
                    append(ch)
                    lastWasSpace = false
                }
            }
        }.trim().lowercase(Locale.ROOT)
    }

    private fun utf8ByteLengthExceeds(text: String, maxBytes: Int): Boolean {
        var bytes = 0L
        var i = 0
        val limit = maxBytes.toLong()
        while (i < text.length) {
            val ch = text[i].code
            when {
                ch <= 0x7F -> bytes += 1L
                ch <= 0x7FF -> bytes += 2L
                ch in 0xD800..0xDBFF && i + 1 < text.length && text[i + 1].code in 0xDC00..0xDFFF -> {
                    bytes += 4L
                    i++
                }
                else -> bytes += 3L
            }
            if (bytes > limit) return true
            i++
        }
        return false
    }

    companion object {
        const val SUPPORTED_SCHEMA_VERSION = 1
        const val MAX_BACKUP_FILE_BYTES = 50 * 1024 * 1024 // 50 MB
        private const val UNCATEGORIZED_CATEGORY_SENTINEL = -1L
        private val KNOWN_TABLE_KEYS = setOf(
            "accounts",
            "categories",
            "tags",
            "transactions",
            "splitItems",
            "transactionTags",
            "budgets",
            "recurringRules",
            "exchangeRates",
            "customCurrencies",
            "persons",
            "personEntries"
        )
    }
}
