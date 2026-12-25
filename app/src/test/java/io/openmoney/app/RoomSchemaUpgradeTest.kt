package io.openmoney.app

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.repository.LedgerRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Verifies that an existing v1.0.0/v1.0.1 SQLite database created strictly from
 * app/schemas/io.openmoney.app.data.local.OpenMoneyDatabase/1.json (with all 12 tables seeded)
 * opens cleanly under the current [OpenMoneyDatabase] with zero data loss and exact balances.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RoomSchemaUpgradeTest {

    private val testDbName = "v1_upgrade_verify.db"

    @After
    fun cleanup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(testDbName)
    }

    @Test
    fun v1SchemaOpensWithAll12TablesSeededAndExactBalances() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(testDbName)

        val schemaFile = listOf(
            File("schemas/io.openmoney.app.data.local.OpenMoneyDatabase/1.json"),
            File("app/schemas/io.openmoney.app.data.local.OpenMoneyDatabase/1.json")
        ).firstOrNull { it.exists() }
            ?: error("Could not locate Room schema 1.json from ${File(".").absolutePath}")

        val root = Json.parseToJsonElement(schemaFile.readText(Charsets.UTF_8)).jsonObject
        val dbObj = root["database"]!!.jsonObject
        assertEquals(1, dbObj["version"]!!.jsonPrimitive.content.toInt())
        val identityHash = dbObj["identityHash"]!!.jsonPrimitive.content
        assertEquals("ac12cbcea36c877e973f0172ff4bff65", identityHash)

        val entities = dbObj["entities"]!!.jsonArray
        assertEquals(12, entities.size)

        // Create raw v1 database purely from 1.json DDL (simulating v1.0.0/v1.0.1 install)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(testDbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        for (entityElem in entities) {
                            val entity = entityElem.jsonObject
                            val tableName = entity["tableName"]!!.jsonPrimitive.content
                            val createSql = entity["createSql"]!!.jsonPrimitive.content
                                .replace("\${TABLE_NAME}", tableName)
                            db.execSQL(createSql)
                            entity["indices"]?.jsonArray?.forEach { idxElem ->
                                val idxSql = idxElem.jsonObject["createSql"]!!.jsonPrimitive.content
                                    .replace("\${TABLE_NAME}", tableName)
                                db.execSQL(idxSql)
                            }
                        }
                        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
                        db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '$identityHash')")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        val rawDb = helper.writableDatabase
        rawDb.beginTransaction()
        try {
            val now = 1_760_000_000_000L
            // 1. custom_currencies
            rawDb.execSQL("INSERT INTO custom_currencies VALUES ('GOLD', 'Gold Gram', 'g', 3)")
            // 2. exchange_rates
            rawDb.execSQL("INSERT INTO exchange_rates VALUES ('USD', 'SYP', '13000', $now)")
            // 3. accounts (Cash USD init 100.00 -> after +500 - 50 - 30 - 40 = 480.00; Bank USD init 200 -> +30 = 230.00)
            rawDb.execSQL(
                "INSERT INTO accounts VALUES (1, 'Cash', 'REGULAR', 'USD', 10000, 48000, NULL, NULL, NULL, NULL, 'wallet', 4279135064, 0, 0, 0, $now)"
            )
            rawDb.execSQL(
                "INSERT INTO accounts VALUES (2, 'Bank', 'SAVINGS', 'USD', 20000, 23000, 100000, NULL, NULL, NULL, 'bank', 4283215696, 0, 0, 1, $now)"
            )
            // 4. categories
            rawDb.execSQL("INSERT INTO categories VALUES (1, 'Food', 'EXPENSE', NULL, 'food', 4294198070, 0, 0)")
            rawDb.execSQL("INSERT INTO categories VALUES (2, 'Groceries', 'EXPENSE', 1, 'cart', 4294198070, 0, 1)")
            rawDb.execSQL("INSERT INTO categories VALUES (3, 'Salary', 'INCOME', NULL, 'work', 4283215696, 0, 0)")
            // 5. tags
            rawDb.execSQL("INSERT INTO tags VALUES (1, 'essential', 4284513675)")
            // 6. transactions
            rawDb.execSQL(
                "INSERT INTO transactions VALUES (1, 'INCOME', 1, NULL, 3, NULL, 50000, NULL, 'USD', NULL, NULL, $now, 'Paycheck', NULL, 0, NULL, NULL, $now, $now)"
            )
            rawDb.execSQL(
                "INSERT INTO transactions VALUES (2, 'EXPENSE', 1, NULL, NULL, NULL, 5000, NULL, 'USD', NULL, NULL, $now, 'Market', NULL, 1, NULL, NULL, $now, $now)"
            )
            rawDb.execSQL(
                "INSERT INTO transactions VALUES (3, 'TRANSFER', 1, 2, NULL, NULL, 3000, 3000, 'USD', 'USD', '1', $now, 'Save', NULL, 0, NULL, NULL, $now, $now)"
            )
            rawDb.execSQL(
                "INSERT INTO transactions VALUES (4, 'DEBT_OUT', 1, NULL, NULL, NULL, 4000, NULL, 'USD', NULL, NULL, $now, 'Omar loan', NULL, 0, 1, NULL, $now, $now)"
            )
            // 7. split_items
            rawDb.execSQL("INSERT INTO split_items VALUES (1, 2, 1, 2, 3000, 'Produce')")
            rawDb.execSQL("INSERT INTO split_items VALUES (2, 2, 1, NULL, 2000, 'Bread')")
            // 8. transaction_tags
            rawDb.execSQL("INSERT INTO transaction_tags VALUES (2, 1)")
            // 9. budgets
            rawDb.execSQL("INSERT INTO budgets VALUES (1, 'Food', 1, 20000, 'USD', 'MONTHLY', 1, 80, 1, $now)")
            // 10. recurring_rules
            rawDb.execSQL(
                "INSERT INTO recurring_rules VALUES (1, 'Internet', 'EXPENSE', 2, NULL, 1, NULL, 5000, NULL, 'USD', 'MONTHLY', 1, ${now + 86400000L}, NULL, 1, 0, 'ISP', 1, $now)"
            )
            // 11. persons
            rawDb.execSQL("INSERT INTO persons VALUES (1, 'Omar', '555-0100', 'Friend', 'USD', 0, $now)")
            // 12. person_entries
            rawDb.execSQL(
                "INSERT INTO person_entries VALUES (1, 1, 'THEY_OWE', 4000, 'USD', $now, NULL, 'Lunch', 1, 1, 4, $now)"
            )
            rawDb.setTransactionSuccessful()
        } finally {
            rawDb.endTransaction()
            helper.close()
        }

        // Reopen with current OpenMoneyDatabase (must NOT throw migration/schema mismatch)
        val roomDb = Room.databaseBuilder(context, OpenMoneyDatabase::class.java, testDbName)
            .allowMainThreadQueries()
            .build()
        try {
            val ledger = LedgerRepository(roomDb)
            assertEquals(1, roomDb.currencyDao().getAllCustomCurrencies().size)
            assertEquals(1, roomDb.currencyDao().getAllExchangeRates().size)
            assertEquals(2, roomDb.accountDao().getAllAccounts().size)
            assertEquals(3, roomDb.categoryDao().getAllCategories().size)
            assertEquals(1, roomDb.tagDao().getAllTags().size)
            assertEquals(4, roomDb.transactionDao().getAllTransactions().size)
            assertEquals(2, roomDb.transactionDao().getAllSplitItems().size)
            assertEquals(1, roomDb.transactionDao().getAllTransactionTags().size)
            assertEquals(1, roomDb.budgetDao().getAllBudgets().size)
            assertEquals(1, roomDb.recurringRuleDao().getAllRules().size)
            assertEquals(1, roomDb.personDao().getAllPersons().size)
            assertEquals(1, roomDb.personDao().getAllEntries().size)

            val audit = ledger.recalculateBalances()
            assertEquals(2, audit.accountsChecked)
            assertEquals(0, audit.accountsFixed)
            assertEquals(48000L, roomDb.accountDao().getById(1L)!!.currentBalanceMinor)
            assertEquals(23000L, roomDb.accountDao().getById(2L)!!.currentBalanceMinor)

            // Verify integrity check passes
            val integrity = roomDb.openHelper.readableDatabase.query("PRAGMA integrity_check").use { c ->
                assertTrue(c.moveToFirst())
                c.getString(0)
            }
            assertEquals("ok", integrity)
        } finally {
            roomDb.close()
        }
    }
}
