package io.openmoney.app.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE isArchived = 0 ORDER BY sortOrder ASC, id ASC")
    fun observeActiveAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY isArchived ASC, sortOrder ASC, id ASC")
    fun observeAllAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllAccounts(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: Long): AccountEntity?

    @Query("SELECT * FROM accounts WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun findByName(name: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE LOWER(name) = LOWER(:name) AND UPPER(currencyCode) = UPPER(:currencyCode) LIMIT 1")
    suspend fun findByNameAndCurrency(name: String, currencyCode: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(account: AccountEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(accounts: List<AccountEntity>)

    @Update
    suspend fun update(account: AccountEntity)

    @Deprecated("Use setBalance with checked MoneyMath arithmetic")
    @Query("UPDATE accounts SET currentBalanceMinor = currentBalanceMinor + :delta WHERE id = :accountId")
    suspend fun adjustBalance(accountId: Long, delta: Long)

    @Query("UPDATE accounts SET currentBalanceMinor = :balanceMinor WHERE id = :accountId")
    suspend fun setBalance(accountId: Long, balanceMinor: Long)

    @Delete
    suspend fun delete(account: AccountEntity)

    @Query("DELETE FROM accounts")
    suspend fun deleteAll()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories WHERE isArchived = 0 ORDER BY sortOrder ASC, id ASC")
    fun observeActiveCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, id ASC")
    fun observeAllCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllCategories(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getById(id: Long): CategoryEntity?

    @Query("SELECT * FROM categories WHERE parentId = :parentId")
    suspend fun getSubcategories(parentId: Long): List<CategoryEntity>

    @Query("DELETE FROM categories WHERE parentId = :parentId")
    suspend fun deleteSubcategories(parentId: Long)

    @Query("SELECT * FROM categories WHERE LOWER(name) = LOWER(:name) AND kind = :kind AND parentId IS NULL LIMIT 1")
    suspend fun findTopLevelByName(name: String, kind: CategoryKind): CategoryEntity?

    @Query("SELECT * FROM categories WHERE LOWER(name) = LOWER(:name) AND parentId = :parentId LIMIT 1")
    suspend fun findSubcategoryByName(name: String, parentId: Long): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(category: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(categories: List<CategoryEntity>)

    @Update
    suspend fun update(category: CategoryEntity)

    @Delete
    suspend fun delete(category: CategoryEntity)

    @Query("DELETE FROM categories")
    suspend fun deleteAll()
}

@Dao
interface TagDao {
    @Query("SELECT * FROM tags ORDER BY name ASC")
    fun observeAllTags(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags ORDER BY name ASC")
    suspend fun getAllTags(): List<TagEntity>

    @Query("SELECT * FROM tags WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun findByName(name: String): TagEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(tag: TagEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(tags: List<TagEntity>)

    @Delete
    suspend fun delete(tag: TagEntity)

    @Query("DELETE FROM tags")
    suspend fun deleteAll()
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY timestamp DESC, id DESC")
    fun observeAllTransactions(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE timestamp >= :startMillis AND timestamp < :endMillis ORDER BY timestamp DESC, id DESC")
    fun observeInPeriod(startMillis: Long, endMillis: Long): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC, id DESC")
    suspend fun getAllTransactions(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE timestamp >= :startMillis AND timestamp < :endMillis ORDER BY timestamp DESC, id DESC")
    suspend fun getInPeriod(startMillis: Long, endMillis: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :accountId OR toAccountId = :accountId")
    suspend fun countForAccount(accountId: Long): Int

    @Query(
        "SELECT COUNT(DISTINCT id) FROM transactions " +
            "WHERE categoryId IN (:categoryIds) OR subcategoryId IN (:categoryIds) " +
            "OR id IN (SELECT transactionId FROM split_items WHERE categoryId IN (:categoryIds) OR subcategoryId IN (:categoryIds))"
    )
    suspend fun countForCategoryIds(categoryIds: List<Long>): Int

    @Query("SELECT * FROM transactions WHERE accountId = :accountId OR toAccountId = :accountId")
    suspend fun getForAccount(accountId: Long): List<TransactionEntity>

    @Query("UPDATE transactions SET categoryId = NULL, subcategoryId = NULL WHERE categoryId = :categoryId")
    suspend fun clearCategory(categoryId: Long)

    @Query("UPDATE transactions SET subcategoryId = NULL WHERE subcategoryId = :subcategoryId")
    suspend fun clearSubcategory(subcategoryId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tx: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(txs: List<TransactionEntity>)

    @Update
    suspend fun update(tx: TransactionEntity)

    @Delete
    suspend fun delete(tx: TransactionEntity)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()

    // Split items
    @Query("SELECT * FROM split_items")
    fun observeAllSplitItems(): Flow<List<SplitItemEntity>>

    @Query("SELECT * FROM split_items")
    suspend fun getAllSplitItems(): List<SplitItemEntity>

    @Query("SELECT * FROM split_items WHERE transactionId = :txId")
    suspend fun getSplitItemsForTransaction(txId: Long): List<SplitItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSplitItems(items: List<SplitItemEntity>)

    @Query("DELETE FROM split_items WHERE transactionId = :txId")
    suspend fun deleteSplitItemsForTransaction(txId: Long)

    @Query("UPDATE split_items SET categoryId = -1, subcategoryId = NULL WHERE categoryId = :categoryId")
    suspend fun clearSplitCategory(categoryId: Long)

    @Query("UPDATE split_items SET subcategoryId = NULL WHERE subcategoryId = :subcategoryId")
    suspend fun clearSplitSubcategory(subcategoryId: Long)

    @Query("DELETE FROM split_items")
    suspend fun deleteAllSplitItems()

    // Transaction tags
    @Query("SELECT * FROM transaction_tags")
    fun observeAllTransactionTags(): Flow<List<TransactionTagCrossRef>>

    @Query("SELECT * FROM transaction_tags")
    suspend fun getAllTransactionTags(): List<TransactionTagCrossRef>

    @Query("SELECT tagId FROM transaction_tags WHERE transactionId = :txId")
    suspend fun getTagIdsForTransaction(txId: Long): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTransactionTags(refs: List<TransactionTagCrossRef>)

    @Query("DELETE FROM transaction_tags WHERE transactionId = :txId")
    suspend fun deleteTagsForTransaction(txId: Long)

    @Query("DELETE FROM transaction_tags")
    suspend fun deleteAllTransactionTags()
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE isActive = 1 ORDER BY categoryId IS NOT NULL, id ASC")
    fun observeActiveBudgets(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets ORDER BY id ASC")
    suspend fun getAllBudgets(): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE id = :id")
    suspend fun getById(id: Long): BudgetEntity?

    @Query("SELECT * FROM budgets WHERE categoryId IS NULL AND isActive = 1 ORDER BY id ASC LIMIT 1")
    suspend fun getActiveOverallBudget(): BudgetEntity?

    @Query("SELECT * FROM budgets WHERE categoryId IS NULL AND isActive = 1 ORDER BY id ASC")
    suspend fun getAllActiveOverallBudgets(): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE categoryId = :categoryId AND periodType = :periodType AND isActive = 1 ORDER BY id ASC")
    suspend fun getActiveByCategoryAndPeriod(categoryId: Long, periodType: BudgetPeriod): List<BudgetEntity>

    @Query("SELECT COUNT(*) FROM budgets WHERE categoryId IN (:categoryIds)")
    suspend fun countForCategoryIds(categoryIds: List<Long>): Int

    @Query("DELETE FROM budgets WHERE categoryId = :categoryId")
    suspend fun deleteByCategoryId(categoryId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(budget: BudgetEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(budgets: List<BudgetEntity>)

    @Update
    suspend fun update(budget: BudgetEntity)

    @Delete
    suspend fun delete(budget: BudgetEntity)

    @Query("DELETE FROM budgets")
    suspend fun deleteAll()
}

@Dao
interface RecurringRuleDao {
    @Query("SELECT * FROM recurring_rules ORDER BY isActive DESC, nextDueMillis ASC")
    fun observeAllRules(): Flow<List<RecurringRuleEntity>>

    @Query("SELECT * FROM recurring_rules WHERE isActive = 1 ORDER BY nextDueMillis ASC")
    suspend fun getActiveRules(): List<RecurringRuleEntity>

    @Query("SELECT * FROM recurring_rules ORDER BY id ASC")
    suspend fun getAllRules(): List<RecurringRuleEntity>

    @Query("SELECT * FROM recurring_rules WHERE id = :id")
    suspend fun getById(id: Long): RecurringRuleEntity?

    @Query("SELECT COUNT(*) FROM recurring_rules WHERE accountId = :accountId OR toAccountId = :accountId")
    suspend fun countForAccount(accountId: Long): Int

    @Query("DELETE FROM recurring_rules WHERE accountId = :accountId OR toAccountId = :accountId")
    suspend fun deleteForAccount(accountId: Long)

    @Query("SELECT COUNT(*) FROM recurring_rules WHERE categoryId IN (:categoryIds) OR subcategoryId IN (:categoryIds)")
    suspend fun countForCategoryIds(categoryIds: List<Long>): Int

    @Query("UPDATE recurring_rules SET categoryId = NULL, subcategoryId = NULL WHERE categoryId = :categoryId")
    suspend fun clearCategory(categoryId: Long)

    @Query("UPDATE recurring_rules SET subcategoryId = NULL WHERE subcategoryId = :subcategoryId")
    suspend fun clearSubcategory(subcategoryId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: RecurringRuleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rules: List<RecurringRuleEntity>)

    @Update
    suspend fun update(rule: RecurringRuleEntity)

    @Delete
    suspend fun delete(rule: RecurringRuleEntity)

    @Query("DELETE FROM recurring_rules")
    suspend fun deleteAll()
}

@Dao
interface CurrencyDao {
    @Query("SELECT * FROM exchange_rates ORDER BY fromCurrency ASC, toCurrency ASC")
    fun observeExchangeRates(): Flow<List<ExchangeRateEntity>>

    @Query("SELECT * FROM exchange_rates")
    suspend fun getAllExchangeRates(): List<ExchangeRateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExchangeRate(rate: ExchangeRateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllExchangeRates(rates: List<ExchangeRateEntity>)

    @Delete
    suspend fun deleteExchangeRate(rate: ExchangeRateEntity)

    @Query("DELETE FROM exchange_rates")
    suspend fun deleteAllExchangeRates()

    @Query("SELECT * FROM custom_currencies ORDER BY code ASC")
    fun observeCustomCurrencies(): Flow<List<CustomCurrencyEntity>>

    @Query("SELECT * FROM custom_currencies ORDER BY code ASC")
    suspend fun getAllCustomCurrencies(): List<CustomCurrencyEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCustomCurrency(currency: CustomCurrencyEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllCustomCurrencies(currencies: List<CustomCurrencyEntity>)

    @Delete
    suspend fun deleteCustomCurrency(currency: CustomCurrencyEntity)

    @Query("DELETE FROM custom_currencies")
    suspend fun deleteAllCustomCurrencies()
}

@Dao
interface PersonDao {
    @Query("SELECT * FROM persons WHERE isArchived = 0 ORDER BY name ASC")
    fun observeActivePersons(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM persons ORDER BY isArchived ASC, name ASC")
    suspend fun getAllPersons(): List<PersonEntity>

    @Query("SELECT * FROM persons WHERE id = :id")
    suspend fun getPersonById(id: Long): PersonEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPerson(person: PersonEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllPersons(persons: List<PersonEntity>)

    @Update
    suspend fun updatePerson(person: PersonEntity)

    @Delete
    suspend fun deletePerson(person: PersonEntity)

    @Query("DELETE FROM persons")
    suspend fun deleteAllPersons()

    @Query("SELECT * FROM person_entries ORDER BY timestamp DESC, id DESC")
    fun observeAllEntries(): Flow<List<PersonEntryEntity>>

    @Query("SELECT * FROM person_entries WHERE personId = :personId ORDER BY timestamp DESC, id DESC")
    fun observeEntriesForPerson(personId: Long): Flow<List<PersonEntryEntity>>

    @Query("SELECT * FROM person_entries ORDER BY timestamp DESC, id DESC")
    suspend fun getAllEntries(): List<PersonEntryEntity>

    @Query("SELECT * FROM person_entries WHERE id = :id")
    suspend fun getEntryById(id: Long): PersonEntryEntity?

    @Query("SELECT * FROM person_entries WHERE personId = :personId ORDER BY timestamp DESC, id DESC")
    suspend fun getEntriesForPerson(personId: Long): List<PersonEntryEntity>

    @Query("SELECT COUNT(*) FROM person_entries WHERE personId = :personId")
    suspend fun countEntriesForPerson(personId: Long): Int

    @Query("SELECT * FROM person_entries WHERE transactionId = :txId LIMIT 1")
    suspend fun getEntryByTransactionId(txId: Long): PersonEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntry(entry: PersonEntryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllEntries(entries: List<PersonEntryEntity>)

    @Delete
    suspend fun deleteEntry(entry: PersonEntryEntity)

    @Query("DELETE FROM person_entries")
    suspend fun deleteAllEntries()
}
