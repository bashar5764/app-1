package io.openmoney.app.data.backup

import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.AccountType
import io.openmoney.app.data.local.BudgetEntity
import io.openmoney.app.data.local.BudgetPeriod
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.CustomCurrencyEntity
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.ExchangeRateEntity
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.local.PersonEntryEntity
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.SplitItemEntity
import io.openmoney.app.data.local.TagEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionTagCrossRef
import io.openmoney.app.data.local.TransactionType
import kotlinx.serialization.Serializable

enum class BackupError {
    INVALID_FORMAT,
    UNSUPPORTED_VERSION,
    CORRUPTED_DATA,
    WRONG_PASSWORD,
    FILE_TOO_LARGE
}

class BackupRestoreException(
    val errorCode: BackupError,
    override val message: String,
    cause: Throwable? = null
) : IllegalArgumentException(message, cause)

@Serializable
data class BackupSnapshot(
    val schemaVersion: Int = 1,
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val appVersion: String = "1.0.0",
    val accounts: List<AccountBackup> = emptyList(),
    val categories: List<CategoryBackup> = emptyList(),
    val tags: List<TagBackup> = emptyList(),
    val transactions: List<TransactionBackup> = emptyList(),
    val splitItems: List<SplitItemBackup> = emptyList(),
    val transactionTags: List<TransactionTagBackup> = emptyList(),
    val budgets: List<BudgetBackup> = emptyList(),
    val recurringRules: List<RecurringRuleBackup> = emptyList(),
    val exchangeRates: List<ExchangeRateBackup> = emptyList(),
    val customCurrencies: List<CustomCurrencyBackup> = emptyList(),
    val persons: List<PersonBackup> = emptyList(),
    val personEntries: List<PersonEntryBackup> = emptyList()
)

@Serializable
data class AccountBackup(
    val id: Long,
    val name: String,
    val type: String,
    val currencyCode: String,
    val initialBalanceMinor: Long,
    val currentBalanceMinor: Long,
    val targetAmountMinor: Long? = null,
    val creditLimitMinor: Long? = null,
    val dueDayOfMonth: Int? = null,
    val debtDirection: String? = null,
    val iconKey: String,
    val colorHex: Long,
    val excludeFromTotal: Boolean,
    val isArchived: Boolean,
    val sortOrder: Int,
    val createdAt: Long
) {
    fun toEntity() = AccountEntity(
        id = id,
        name = name,
        type = AccountType.valueOf(type),
        currencyCode = currencyCode,
        initialBalanceMinor = initialBalanceMinor,
        currentBalanceMinor = currentBalanceMinor,
        targetAmountMinor = targetAmountMinor,
        creditLimitMinor = creditLimitMinor,
        dueDayOfMonth = dueDayOfMonth,
        debtDirection = debtDirection?.let { DebtDirection.valueOf(it) },
        iconKey = iconKey,
        colorHex = colorHex,
        excludeFromTotal = excludeFromTotal,
        isArchived = isArchived,
        sortOrder = sortOrder,
        createdAt = createdAt
    )

    companion object {
        fun from(e: AccountEntity) = AccountBackup(
            id = e.id, name = e.name, type = e.type.name, currencyCode = e.currencyCode,
            initialBalanceMinor = e.initialBalanceMinor, currentBalanceMinor = e.currentBalanceMinor,
            targetAmountMinor = e.targetAmountMinor, creditLimitMinor = e.creditLimitMinor,
            dueDayOfMonth = e.dueDayOfMonth, debtDirection = e.debtDirection?.name,
            iconKey = e.iconKey, colorHex = e.colorHex, excludeFromTotal = e.excludeFromTotal,
            isArchived = e.isArchived, sortOrder = e.sortOrder, createdAt = e.createdAt
        )
    }
}

@Serializable
data class CategoryBackup(
    val id: Long,
    val name: String,
    val kind: String,
    val parentId: Long? = null,
    val iconKey: String,
    val colorHex: Long,
    val isArchived: Boolean,
    val sortOrder: Int
) {
    fun toEntity() = CategoryEntity(
        id = id, name = name, kind = CategoryKind.valueOf(kind), parentId = parentId,
        iconKey = iconKey, colorHex = colorHex, isArchived = isArchived, sortOrder = sortOrder
    )
    companion object {
        fun from(e: CategoryEntity) = CategoryBackup(
            e.id, e.name, e.kind.name, e.parentId, e.iconKey, e.colorHex, e.isArchived, e.sortOrder
        )
    }
}

@Serializable
data class TagBackup(val id: Long, val name: String, val colorHex: Long) {
    fun toEntity() = TagEntity(id, name, colorHex)
    companion object { fun from(e: TagEntity) = TagBackup(e.id, e.name, e.colorHex) }
}

@Serializable
data class TransactionBackup(
    val id: Long,
    val type: String,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val subcategoryId: Long? = null,
    val amountMinor: Long,
    val toAmountMinor: Long? = null,
    val currencyCode: String,
    val toCurrencyCode: String? = null,
    val exchangeRate: String? = null,
    val timestamp: Long,
    val note: String,
    val receiptPath: String? = null,
    val isSplit: Boolean,
    val personId: Long? = null,
    val recurringRuleId: Long? = null,
    val createdAt: Long,
    val updatedAt: Long
) {
    fun toEntity() = TransactionEntity(
        id = id, type = TransactionType.valueOf(type), accountId = accountId, toAccountId = toAccountId,
        categoryId = categoryId, subcategoryId = subcategoryId, amountMinor = amountMinor,
        toAmountMinor = toAmountMinor, currencyCode = currencyCode, toCurrencyCode = toCurrencyCode,
        exchangeRate = exchangeRate, timestamp = timestamp, note = note, receiptPath = receiptPath,
        isSplit = isSplit, personId = personId, recurringRuleId = recurringRuleId,
        createdAt = createdAt, updatedAt = updatedAt
    )
    companion object {
        fun from(e: TransactionEntity) = TransactionBackup(
            e.id, e.type.name, e.accountId, e.toAccountId, e.categoryId, e.subcategoryId,
            e.amountMinor, e.toAmountMinor, e.currencyCode, e.toCurrencyCode, e.exchangeRate,
            e.timestamp, e.note, e.receiptPath, e.isSplit, e.personId, e.recurringRuleId,
            e.createdAt, e.updatedAt
        )
    }
}

@Serializable
data class SplitItemBackup(
    val id: Long,
    val transactionId: Long,
    val categoryId: Long,
    val subcategoryId: Long? = null,
    val amountMinor: Long,
    val note: String
) {
    fun toEntity() = SplitItemEntity(id, transactionId, categoryId, subcategoryId, amountMinor, note)
    companion object {
        fun from(e: SplitItemEntity) = SplitItemBackup(e.id, e.transactionId, e.categoryId, e.subcategoryId, e.amountMinor, e.note)
    }
}

@Serializable
data class TransactionTagBackup(val transactionId: Long, val tagId: Long) {
    fun toEntity() = TransactionTagCrossRef(transactionId, tagId)
    companion object {
        fun from(e: TransactionTagCrossRef) = TransactionTagBackup(e.transactionId, e.tagId)
    }
}

@Serializable
data class BudgetBackup(
    val id: Long,
    val name: String,
    val categoryId: Long? = null,
    val limitMinor: Long,
    val currencyCode: String,
    val periodType: String,
    val rolloverEnabled: Boolean,
    val alertThresholdPct: Int,
    val isActive: Boolean,
    val createdAt: Long
) {
    fun toEntity() = BudgetEntity(
        id, name, categoryId, limitMinor, currencyCode, BudgetPeriod.valueOf(periodType),
        rolloverEnabled, alertThresholdPct, isActive, createdAt
    )
    companion object {
        fun from(e: BudgetEntity) = BudgetBackup(
            e.id, e.name, e.categoryId, e.limitMinor, e.currencyCode, e.periodType.name,
            e.rolloverEnabled, e.alertThresholdPct, e.isActive, e.createdAt
        )
    }
}

@Serializable
data class RecurringRuleBackup(
    val id: Long,
    val title: String,
    val type: String,
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val subcategoryId: Long? = null,
    val amountMinor: Long,
    val toAmountMinor: Long? = null,
    val currencyCode: String,
    val frequency: String,
    val intervalCount: Int,
    val nextDueMillis: Long,
    val endDateMillis: Long? = null,
    val autoPost: Boolean,
    val pendingConfirmation: Boolean,
    val note: String,
    val isActive: Boolean,
    val createdAt: Long
) {
    fun toEntity() = RecurringRuleEntity(
        id, title, TransactionType.valueOf(type), accountId, toAccountId, categoryId, subcategoryId,
        amountMinor, toAmountMinor, currencyCode, RecurrenceFrequency.valueOf(frequency),
        intervalCount, nextDueMillis, endDateMillis, autoPost, pendingConfirmation, note, isActive, createdAt
    )
    companion object {
        fun from(e: RecurringRuleEntity) = RecurringRuleBackup(
            e.id, e.title, e.type.name, e.accountId, e.toAccountId, e.categoryId, e.subcategoryId,
            e.amountMinor, e.toAmountMinor, e.currencyCode, e.frequency.name, e.intervalCount,
            e.nextDueMillis, e.endDateMillis, e.autoPost, e.pendingConfirmation, e.note, e.isActive, e.createdAt
        )
    }
}

@Serializable
data class ExchangeRateBackup(
    val fromCurrency: String,
    val toCurrency: String,
    val rateDecimal: String,
    val updatedAt: Long
) {
    fun toEntity() = ExchangeRateEntity(fromCurrency, toCurrency, rateDecimal, updatedAt)
    companion object {
        fun from(e: ExchangeRateEntity) = ExchangeRateBackup(e.fromCurrency, e.toCurrency, e.rateDecimal, e.updatedAt)
    }
}

@Serializable
data class CustomCurrencyBackup(
    val code: String,
    val name: String,
    val symbol: String,
    val decimals: Int
) {
    fun toEntity() = CustomCurrencyEntity(code, name, symbol, decimals)
    companion object {
        fun from(e: CustomCurrencyEntity) = CustomCurrencyBackup(e.code, e.name, e.symbol, e.decimals)
    }
}

@Serializable
data class PersonBackup(
    val id: Long,
    val name: String,
    val contact: String,
    val note: String,
    val currencyCode: String,
    val isArchived: Boolean,
    val createdAt: Long
) {
    fun toEntity() = PersonEntity(id, name, contact, note, currencyCode, isArchived, createdAt)
    companion object {
        fun from(e: PersonEntity) = PersonBackup(e.id, e.name, e.contact, e.note, e.currencyCode, e.isArchived, e.createdAt)
    }
}

@Serializable
data class PersonEntryBackup(
    val id: Long,
    val personId: Long,
    val direction: String,
    val amountMinor: Long,
    val currencyCode: String,
    val timestamp: Long,
    val dueDateMillis: Long? = null,
    val note: String,
    val moveMoney: Boolean,
    val accountId: Long? = null,
    val transactionId: Long? = null,
    val createdAt: Long
) {
    fun toEntity() = PersonEntryEntity(
        id, personId, DebtDirection.valueOf(direction), amountMinor, currencyCode, timestamp,
        dueDateMillis, note, moveMoney, accountId, transactionId, createdAt
    )
    companion object {
        fun from(e: PersonEntryEntity) = PersonEntryBackup(
            e.id, e.personId, e.direction.name, e.amountMinor, e.currencyCode, e.timestamp,
            e.dueDateMillis, e.note, e.moveMoney, e.accountId, e.transactionId, e.createdAt
        )
    }
}
