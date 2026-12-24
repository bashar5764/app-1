package io.openmoney.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class AccountType {
    REGULAR,
    SAVINGS,
    CREDIT_CARD,
    DEBT
}

enum class CategoryKind {
    EXPENSE,
    INCOME
}

enum class TransactionType {
    EXPENSE,
    INCOME,
    TRANSFER,
    ADJUSTMENT,
    DEBT_OUT, // Lending / repaying debt out of an account (not an expense)
    DEBT_IN   // Borrowing / receiving debt repayment into an account (not income)
}

enum class BudgetPeriod {
    DAILY,
    WEEKLY,
    BIWEEKLY,
    MONTHLY
}

enum class RecurrenceFrequency {
    DAILY,
    WEEKLY,
    BIWEEKLY,
    MONTHLY,
    YEARLY
}

enum class DebtDirection {
    THEY_OWE, // Positive for me (receivable)
    I_OWE     // Negative for me (payable)
}

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val type: AccountType = AccountType.REGULAR,
    val currencyCode: String = "USD",
    val initialBalanceMinor: Long = 0L,
    val currentBalanceMinor: Long = 0L,
    val targetAmountMinor: Long? = null,
    val creditLimitMinor: Long? = null,
    val dueDayOfMonth: Int? = null,
    val debtDirection: DebtDirection? = null,
    val iconKey: String = "wallet",
    val colorHex: Long = 0xFF0E6B58L,
    val excludeFromTotal: Boolean = false,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "categories",
    indices = [Index("parentId"), Index("kind")]
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val kind: CategoryKind,
    val parentId: Long? = null,
    val iconKey: String = "category",
    val colorHex: Long = 0xFF4CAF50L,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0
)

@Entity(
    tableName = "tags",
    indices = [Index(value = ["name"], unique = true)]
)
data class TagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val colorHex: Long = 0xFF607D8BL
)

@Entity(
    tableName = "transactions",
    indices = [
        Index("accountId"),
        Index("toAccountId"),
        Index("categoryId"),
        Index("subcategoryId"),
        Index("timestamp"),
        Index("type"),
        Index("personId")
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val type: TransactionType,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val subcategoryId: Long? = null,
    val amountMinor: Long,
    val toAmountMinor: Long? = null,
    val currencyCode: String = "USD",
    val toCurrencyCode: String? = null,
    val exchangeRate: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val note: String = "",
    val receiptPath: String? = null,
    val isSplit: Boolean = false,
    val personId: Long? = null,
    val recurringRuleId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "split_items",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transactionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("transactionId"), Index("categoryId")]
)
data class SplitItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val transactionId: Long,
    val categoryId: Long,
    val subcategoryId: Long? = null,
    val amountMinor: Long,
    val note: String = ""
)

@Entity(
    tableName = "transaction_tags",
    primaryKeys = ["transactionId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transactionId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("tagId")]
)
data class TransactionTagCrossRef(
    val transactionId: Long,
    val tagId: Long
)

@Entity(
    tableName = "budgets",
    indices = [Index("categoryId")]
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val categoryId: Long? = null, // null = Overall Budget
    val limitMinor: Long,
    val currencyCode: String = "USD",
    val periodType: BudgetPeriod = BudgetPeriod.MONTHLY,
    val rolloverEnabled: Boolean = false,
    val alertThresholdPct: Int = 80,
    val isActive: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "recurring_rules",
    indices = [Index("nextDueMillis"), Index("isActive")]
)
data class RecurringRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val type: TransactionType = TransactionType.EXPENSE,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val subcategoryId: Long? = null,
    val amountMinor: Long,
    val toAmountMinor: Long? = null,
    val currencyCode: String = "USD",
    val frequency: RecurrenceFrequency = RecurrenceFrequency.MONTHLY,
    val intervalCount: Int = 1,
    val nextDueMillis: Long,
    val endDateMillis: Long? = null,
    val autoPost: Boolean = true,
    val pendingConfirmation: Boolean = false,
    val note: String = "",
    val isActive: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "exchange_rates",
    primaryKeys = ["fromCurrency", "toCurrency"]
)
data class ExchangeRateEntity(
    val fromCurrency: String,
    val toCurrency: String,
    val rateDecimal: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "custom_currencies")
data class CustomCurrencyEntity(
    @PrimaryKey val code: String,
    val name: String,
    val symbol: String,
    val decimals: Int = 2
)

@Entity(tableName = "persons")
data class PersonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val contact: String = "",
    val note: String = "",
    val currencyCode: String = "USD",
    val isArchived: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "person_entries",
    foreignKeys = [
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["personId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("personId"), Index("transactionId")]
)
data class PersonEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val personId: Long,
    val direction: DebtDirection,
    val amountMinor: Long,
    val currencyCode: String = "USD",
    val timestamp: Long = System.currentTimeMillis(),
    val dueDateMillis: Long? = null,
    val note: String = "",
    val moveMoney: Boolean = true,
    val accountId: Long? = null,
    @ColumnInfo(name = "transactionId") val transactionId: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)
