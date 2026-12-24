package io.openmoney.app.data.local

import androidx.room.withTransaction
import java.util.Locale

/**
 * Seeds 1Money-style default accounts, expense/income categories, and subcategories
 * localized for English or Arabic based on the active language.
 */
object SeedData {
    data class CategorySeed(
        val enName: String,
        val arName: String,
        val iconKey: String,
        val colorHex: Long,
        val subcategories: List<Pair<String, String>> = emptyList()
    )

    private val defaultExpenseCategories = listOf(
        CategorySeed(
            "Food & Groceries", "طعام وبقالة", "restaurant", 0xFFE57373L,
            listOf("Groceries" to "بقالة", "Cafes & Restaurants" to "مطاعم ومقاهي", "Fast Food" to "وجبات سريعة")
        ),
        CategorySeed(
            "Transport", "مواصلات", "directions_car", 0xFF64B5F6L,
            listOf("Fuel" to "وقود", "Taxi & Ride" to "تاكسي", "Public Transit" to "نقل عام")
        ),
        CategorySeed(
            "Home & Bills", "المنزل والفواتير", "home", 0xFFFFB74DL,
            listOf("Rent" to "إيجار", "Electricity & Water" to "كهرباء وماء", "Internet & Phone" to "إنترنت وهاتف")
        ),
        CategorySeed(
            "Shopping", "تسوق", "shopping_bag", 0xFFBA68C8L,
            listOf("Clothes" to "ملابس", "Electronics" to "إلكترونيات")
        ),
        CategorySeed(
            "Health", "صحة", "medical_services", 0xFF4DB6ACL,
            listOf("Pharmacy" to "صيدلية", "Doctor" to "طبيب")
        ),
        CategorySeed(
            "Entertainment", "ترفيه", "movie", 0xFFFF8A65L,
            listOf("Subscriptions" to "اشتراكات", "Outings" to "نزهات")
        ),
        CategorySeed(
            "Education", "تعليم", "school", 0xFF7986CBL,
            listOf("Books" to "كتب", "Courses" to "دورات")
        ),
        CategorySeed(
            "Gifts & Charity", "هدايا وتبرعات", "card_giftcard", 0xFFF06292L
        ),
        CategorySeed(
            "Sports & Fitness", "رياضة", "fitness_center", 0xFF81C784L
        ),
        CategorySeed(
            "Travel", "سفر", "flight", 0xFF4FC3F7L
        ),
        CategorySeed(
            "Family & Kids", "العائلة والأطفال", "family_restroom", 0xFFA1887FL
        ),
        CategorySeed(
            "Other", "أخرى", "more_horiz", 0xFF90A4AEL
        )
    )

    private val defaultIncomeCategories = listOf(
        CategorySeed("Salary", "راتب", "payments", 0xFF2E7D32L),
        CategorySeed("Freelance & Business", "عمل حر وتجارة", "work", 0xFF00897BL),
        CategorySeed("Investments", "استثمارات", "trending_up", 0xFF1565C0L),
        CategorySeed("Gifts Received", "هدايا مستلمة", "redeem", 0xFF7B1FA2L),
        CategorySeed("Refunds & Other", "استرداد وأخرى", "savings", 0xFF558B2FL)
    )

    suspend fun populateDefaults(
        db: OpenMoneyDatabase,
        baseCurrency: String,
        isArabic: Boolean = Locale.getDefault().language == "ar"
    ): Long {
        var defaultAccountId = 0L
        db.withTransaction {
            val accountDao = db.accountDao()
            val categoryDao = db.categoryDao()

            if (accountDao.getAllAccounts().isEmpty()) {
                defaultAccountId = accountDao.insert(
                    AccountEntity(
                        name = if (isArabic) "نقدي" else "Cash",
                        type = AccountType.REGULAR,
                        currencyCode = baseCurrency,
                        iconKey = "payments",
                        colorHex = 0xFF2E7D32L,
                        sortOrder = 0
                    )
                )
                accountDao.insert(
                    AccountEntity(
                        name = if (isArabic) "بطاقة بنكية" else "Bank Card",
                        type = AccountType.REGULAR,
                        currencyCode = baseCurrency,
                        iconKey = "credit_card",
                        colorHex = 0xFF1565C0L,
                        sortOrder = 1
                    )
                )
                val baseInfo = io.openmoney.app.core.money.CurrencyCatalog.find(baseCurrency)
                val targetMajor = when (baseInfo.decimals) {
                    0 -> java.math.BigDecimal("1000000")
                    else -> java.math.BigDecimal("1000")
                }
                val defaultGoalMinor = io.openmoney.app.core.money.MoneyMath.toMinorUnits(targetMajor, baseInfo.decimals)
                accountDao.insert(
                    AccountEntity(
                        name = if (isArabic) "صندوق الطوارئ" else "Emergency Savings",
                        type = AccountType.SAVINGS,
                        currencyCode = baseCurrency,
                        targetAmountMinor = defaultGoalMinor,
                        iconKey = "savings",
                        colorHex = 0xFF00897BL,
                        sortOrder = 2
                    )
                )
            }

            if (categoryDao.getAllCategories().isEmpty()) {
                defaultExpenseCategories.forEachIndexed { idx, seed ->
                    val parentId = categoryDao.insert(
                        CategoryEntity(
                            name = if (isArabic) seed.arName else seed.enName,
                            kind = CategoryKind.EXPENSE,
                            iconKey = seed.iconKey,
                            colorHex = seed.colorHex,
                            sortOrder = idx
                        )
                    )
                    seed.subcategories.forEachIndexed { subIdx, (enSub, arSub) ->
                        categoryDao.insert(
                            CategoryEntity(
                                name = if (isArabic) arSub else enSub,
                                kind = CategoryKind.EXPENSE,
                                parentId = parentId,
                                iconKey = seed.iconKey,
                                colorHex = seed.colorHex,
                                sortOrder = subIdx
                            )
                        )
                    }
                }
                defaultIncomeCategories.forEachIndexed { idx, seed ->
                    categoryDao.insert(
                        CategoryEntity(
                            name = if (isArabic) seed.arName else seed.enName,
                            kind = CategoryKind.INCOME,
                            iconKey = seed.iconKey,
                            colorHex = seed.colorHex,
                            sortOrder = idx
                        )
                    )
                }
            }
        }
        return defaultAccountId
    }
}
