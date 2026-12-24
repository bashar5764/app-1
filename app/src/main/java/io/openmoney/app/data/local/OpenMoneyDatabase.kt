package io.openmoney.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class OpenMoneyConverters {
    @TypeConverter fun fromAccountType(v: AccountType): String = v.name
    @TypeConverter fun toAccountType(v: String): AccountType = AccountType.valueOf(v)

    @TypeConverter fun fromCategoryKind(v: CategoryKind): String = v.name
    @TypeConverter fun toCategoryKind(v: String): CategoryKind = CategoryKind.valueOf(v)

    @TypeConverter fun fromTransactionType(v: TransactionType): String = v.name
    @TypeConverter fun toTransactionType(v: String): TransactionType = TransactionType.valueOf(v)

    @TypeConverter fun fromBudgetPeriod(v: BudgetPeriod): String = v.name
    @TypeConverter fun toBudgetPeriod(v: String): BudgetPeriod = BudgetPeriod.valueOf(v)

    @TypeConverter fun fromRecurrenceFrequency(v: RecurrenceFrequency): String = v.name
    @TypeConverter fun toRecurrenceFrequency(v: String): RecurrenceFrequency = RecurrenceFrequency.valueOf(v)

    @TypeConverter fun fromDebtDirection(v: DebtDirection?): String? = v?.name
    @TypeConverter fun toDebtDirection(v: String?): DebtDirection? = v?.let { DebtDirection.valueOf(it) }
}

@Database(
    entities = [
        AccountEntity::class,
        CategoryEntity::class,
        TagEntity::class,
        TransactionEntity::class,
        SplitItemEntity::class,
        TransactionTagCrossRef::class,
        BudgetEntity::class,
        RecurringRuleEntity::class,
        ExchangeRateEntity::class,
        CustomCurrencyEntity::class,
        PersonEntity::class,
        PersonEntryEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(OpenMoneyConverters::class)
abstract class OpenMoneyDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun tagDao(): TagDao
    abstract fun transactionDao(): TransactionDao
    abstract fun budgetDao(): BudgetDao
    abstract fun recurringRuleDao(): RecurringRuleDao
    abstract fun currencyDao(): CurrencyDao
    abstract fun personDao(): PersonDao

    companion object {
        const val DATABASE_NAME = "openmoney.db"

        fun create(context: Context): OpenMoneyDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                OpenMoneyDatabase::class.java,
                DATABASE_NAME
            ).build()
        }
    }
}
