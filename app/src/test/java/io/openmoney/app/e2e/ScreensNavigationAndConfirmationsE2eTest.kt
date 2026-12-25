package io.openmoney.app.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.OpenMoneyApp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.core.prefs.UserPreferences
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.BudgetEntity
import io.openmoney.app.data.local.BudgetPeriod
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.AccountDeleteImpact
import io.openmoney.app.data.repository.BudgetProgress
import io.openmoney.app.data.repository.CategoryDeleteImpact
import io.openmoney.app.ui.screens.accounts.AccountsScreen
import io.openmoney.app.ui.screens.budget.BudgetScreen
import io.openmoney.app.ui.screens.categories.CategoriesScreen
import io.openmoney.app.ui.screens.overview.OverviewScreen
import io.openmoney.app.ui.screens.settings.SettingsScreen
import io.openmoney.app.ui.screens.transactions.TransactionsScreen
import io.openmoney.app.ui.theme.OpenMoneyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = OpenMoneyApp::class)
class ScreensNavigationAndConfirmationsE2eTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val usd = CurrencyCatalog.find("USD", emptyList())

    @Test
    fun accountsArchivedToggleLockedCurrencyAndDeleteImpactConfirmation() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val activeAcc = AccountEntity(id = 1L, name = "Checking", currencyCode = "USD", currentBalanceMinor = 100_00L)
        val archivedAcc = AccountEntity(id = 2L, name = "Old Vault", currencyCode = "USD", isArchived = true)
        var unarchivedId: Long? = null
        var deletedId: Long? = null

        composeRule.setContent {
            OpenMoneyTheme {
                AccountsScreen(
                    accounts = listOf(activeAcc, archivedAcc),
                    persons = emptyList(),
                    totalNetWorthBaseMinor = 100_00L,
                    perCurrencyTotals = mapOf("USD" to 100_00L),
                    baseCurrency = usd,
                    customCurrencies = emptyList(),
                    privacyMode = false,
                    onTogglePrivacy = {},
                    onSaveAccount = {},
                    onArchiveAccount = { id, arch -> if (!arch) unarchivedId = id },
                    onDeleteAccount = { deletedId = it },
                    onQuickTransferFrom = {},
                    onSavePerson = {},
                    onDeletePerson = {},
                    onRecordPersonEntry = { _, _, _, _, _, _, _ -> Result.failure(IllegalStateException("Boom")) },
                    onDeletePersonEntry = {},
                    onHasTransactionsForAccount = { id -> id == 1L },
                    onLoadAccountDeleteImpact = { AccountDeleteImpact(transactionCount = 3, recurringRuleCount = 1) },
                    onLoadPersonDeleteImpact = { 2 }
                )
            }
        }

        // Archived account toggle reveals Old Vault
        composeRule.onNodeWithText(app.getString(R.string.show_archived)).performScrollTo().performClick()
        composeRule.onNodeWithText("Old Vault").assertIsDisplayed()
        assertEquals(null, unarchivedId)

        // Open edit dialog for Checking (has transactions) -> shows locked currency hint & impact delete confirm
        composeRule.onNodeWithText("Checking").performScrollTo().performClick()
        composeRule.onNodeWithText(app.getString(R.string.currency_locked_hint)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(app.getString(R.string.delete)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.confirm_delete_account_title)).assertIsDisplayed()
        composeRule.onNodeWithText("3 transactions", substring = true).assertIsDisplayed()
        composeRule.onAllNodesWithText(app.getString(R.string.cancel)).onLast().performClick()
        assertEquals(null, deletedId)
    }

    @Test
    fun categoriesEditToggleAndImpactDeleteConfirmation() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val cat = CategoryEntity(id = 1L, name = "Groceries", kind = CategoryKind.EXPENSE)
        var deleted = false

        composeRule.setContent {
            OpenMoneyTheme {
                CategoriesScreen(
                    period = PeriodCalculator.currentPeriod(PeriodType.MONTH),
                    categories = listOf(cat),
                    expenseBreakdown = emptyList(),
                    incomeBreakdown = emptyList(),
                    baseCurrency = usd,
                    privacyMode = false,
                    onPreviousPeriod = {},
                    onNextPeriod = {},
                    onSelectPeriodType = {},
                    onQuickAddForCategory = { _, _ -> },
                    onSaveCategory = {},
                    onDeleteCategory = { deleted = true },
                    onLoadDeleteImpact = { CategoryDeleteImpact(1, 4, 1, 2) }
                )
            }
        }

        composeRule.onNodeWithText(app.getString(R.string.edit_categories)).performClick()
        composeRule.onNodeWithText(app.getString(R.string.done)).assertIsDisplayed()
        composeRule.onNodeWithText("Groceries").performClick()
        composeRule.onNodeWithContentDescription(app.getString(R.string.delete)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.confirm_delete_category_title)).assertIsDisplayed()
        composeRule.onNodeWithText("4 transactions", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.delete)).performClick()
        composeRule.waitForIdle()
        assertTrue(deleted)
    }

    @Test
    fun transactionsAllPeriodCalendarShowsCurrentMonthNot1970AndRecurringGuard() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        var confirmCalls = 0
        val rule = RecurringRuleEntity(
            id = 5L,
            title = "Rent",
            type = TransactionType.EXPENSE,
            accountId = 1L,
            amountMinor = 800_00L,
            currencyCode = "USD",
            frequency = RecurrenceFrequency.MONTHLY,
            nextDueMillis = System.currentTimeMillis(),
            autoPost = false,
            pendingConfirmation = true
        )

        composeRule.setContent {
            OpenMoneyTheme {
                TransactionsScreen(
                    period = PeriodCalculator.currentPeriod(PeriodType.ALL),
                    transactions = emptyList(),
                    accounts = listOf(AccountEntity(id = 1L, name = "Cash", currencyCode = "USD")),
                    categories = emptyList(),
                    tags = emptyList(),
                    recurringRules = listOf(rule),
                    customCurrencies = emptyList(),
                    baseCurrency = usd,
                    privacyMode = false,
                    onPreviousPeriod = {},
                    onNextPeriod = {},
                    onSelectPeriodType = {},
                    onEditTransaction = {},
                    onConfirmRecurring = { confirmCalls++ },
                    onSkipRecurring = {}
                )
            }
        }

        // Rapid double-click on Confirm recurring calls callback once
        val confirmBtn = composeRule.onNodeWithText(app.getString(R.string.confirm_now))
        confirmBtn.performClick()
        confirmBtn.performClick()
        assertEquals(1, confirmCalls)

        // Calendar view under ALL period shows current month/year, NEVER 1970
        composeRule.onNodeWithContentDescription(app.getString(R.string.calendar_view)).performClick()
        val expectedHeader = LocalDate.now().format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
        composeRule.onNodeWithText(expectedHeader).assertIsDisplayed()
    }

    @Test
    fun budgetShowsSafeToSpendMissingRateWarningAndDeleteConfirm() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val food = CategoryEntity(id = 10L, name = "Food", kind = CategoryKind.EXPENSE)
        val overallBudget = BudgetEntity(id = 1L, name = "Monthly Plan", limitMinor = 500_00L, currencyCode = "USD", periodType = BudgetPeriod.MONTHLY)
        val catBudget = BudgetEntity(id = 2L, name = "Food Cap", categoryId = food.id, limitMinor = 200_00L, currencyCode = "USD", periodType = BudgetPeriod.MONTHLY)
        val period = PeriodCalculator.currentPeriod(PeriodType.MONTH)
        val overallProgress = BudgetProgress(
            budget = overallBudget,
            category = null,
            period = period,
            effectiveLimitMinor = 500_00L,
            rolloverDeltaMinor = 0L,
            spentMinor = 450_00L,
            remainingMinor = 50_00L,
            progressFraction = 0.9f,
            safeToSpendPerDayMinor = 16_66L,
            daysRemaining = 3L,
            isWarning = true,
            isExceeded = false,
            missingRateCurrencies = listOf("SYP")
        )
        val catProgress = BudgetProgress(
            budget = catBudget,
            category = food,
            period = period,
            effectiveLimitMinor = 200_00L,
            rolloverDeltaMinor = 0L,
            spentMinor = 180_00L,
            remainingMinor = 20_00L,
            progressFraction = 0.9f,
            safeToSpendPerDayMinor = 6_66L,
            daysRemaining = 3L,
            isWarning = true,
            isExceeded = false
        )
        var deletedId: Long? = null

        composeRule.setContent {
            OpenMoneyTheme {
                BudgetScreen(
                    budgetProgressList = listOf(overallProgress, catProgress),
                    categories = listOf(food),
                    baseCurrency = usd,
                    customCurrencies = emptyList(),
                    privacyMode = false,
                    onSaveBudget = {},
                    onDeleteBudget = { deletedId = it.id }
                )
            }
        }

        composeRule.onNodeWithText(app.getString(R.string.safe_to_spend_today)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.missing_rate_warning, "SYP")).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(app.getString(R.string.budget_warning_near)).assertIsDisplayed()

        // Tap category budget -> open edit dialog -> Delete -> confirmation dialog -> Delete
        composeRule.onNodeWithText("Food Cap").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription(app.getString(R.string.delete)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.confirm_delete_generic_title)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.delete)).performClick()
        composeRule.waitForIdle()
        assertEquals(2L, deletedId)
    }

    @Test
    fun overviewPdfExportButtonDisabledWhileExporting() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        composeRule.setContent {
            OpenMoneyTheme {
                OverviewScreen(
                    period = PeriodCalculator.currentPeriod(PeriodType.MONTH),
                    periodIncomeMinor = 1000_00L,
                    periodExpenseMinor = 400_00L,
                    expenseBreakdown = emptyList(),
                    incomeBreakdown = emptyList(),
                    sixMonthTrends = emptyList(),
                    baseCurrency = usd,
                    privacyMode = false,
                    isExportingPdf = true,
                    onPreviousPeriod = {},
                    onNextPeriod = {},
                    onSelectPeriodType = {},
                    onExportPdfReport = {}
                )
            }
        }

        composeRule.onNodeWithText(app.getString(R.string.export_pdf_report))
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun settingsFxCommaArabicDigitsAndSelfRateRejection() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        var savedRate: BigDecimal? = null
        val customGold = CurrencyInfo("GOLD", "Gold Gram", "g", 2)

        composeRule.setContent {
            OpenMoneyTheme {
                SettingsScreen(
                    prefs = UserPreferences(onboardingCompleted = true, baseCurrency = "USD"),
                    accounts = listOf(AccountEntity(id = 1L, name = "Vault", currencyCode = "GOLD")),
                    categories = emptyList(),
                    exchangeRates = emptyList(),
                    customCurrencies = listOf(customGold),
                    recurringRules = emptyList(),
                    onBack = {},
                    onSetThemeMode = {},
                    onSetDynamicColor = {},
                    onSetLanguage = {},
                    onSetBaseCurrency = {},
                    onSetMonthStartDay = {},
                    onSaveExchangeRate = { _, _, r -> savedRate = r },
                    onDeleteExchangeRate = {},
                    onSaveCustomCurrency = { _, _, _, _ -> },
                    onDeleteCustomCurrency = {},
                    onSaveRecurringRule = {},
                    onDeleteRecurringRule = {},
                    onSetPin = {},
                    onRemovePin = {},
                    onSetBiometric = {},
                    onSetPrivacyMode = {},
                    onSetScreenSecurity = {},
                    onExportJson = {},
                    onImportJson = {},
                    onExportEncrypted = { _, _ -> },
                    onImportEncrypted = { _, _ -> },
                    onExportSqlite = {},
                    onExportCsv = {},
                    onImportCsv = {},
                    onImport1MoneyCsv = {},
                    onConfigureAutoBackup = { _, _, _ -> },
                    onRecalculateBalances = {}
                )
            }
        }

        // Scroll to Exchange Rates section and tap its "+ Add" button
        composeRule.onNodeWithText(app.getString(R.string.exchange_rates)).performScrollTo()
        composeRule.onAllNodesWithText(app.getString(R.string.add)).onFirst().performClick()

        // Reject self-rate USD -> USD (from already defaults to USD, to defaults to EUR)
        composeRule.onNodeWithText(app.getString(R.string.to_currency_hint)).performTextClearance()
        composeRule.onNodeWithText(app.getString(R.string.to_currency_hint)).performTextInput("USD")
        composeRule.onNodeWithText("1 USD = ? USD").performTextInput("1")
        composeRule.onNodeWithText(app.getString(R.string.save)).performClick()
        composeRule.onNodeWithText(app.getString(R.string.error_invalid_rate)).assertIsDisplayed()
        assertEquals(null, savedRate)

        // Accept Arabic digits with comma decimal separator ("١,٢٥" -> 1.25)
        composeRule.onNodeWithText(app.getString(R.string.to_currency_hint)).performTextClearance()
        composeRule.onNodeWithText(app.getString(R.string.to_currency_hint)).performTextInput("EUR")
        composeRule.onNodeWithText("1 USD = ? EUR").performTextClearance()
        composeRule.onNodeWithText("1 USD = ? EUR").performTextInput("١,٢٥")
        composeRule.onNodeWithText(app.getString(R.string.save)).performClick()
        composeRule.waitForIdle()
        assertEquals(0, BigDecimal("1.25").compareTo(savedRate))
    }
}
