package io.openmoney.app.e2e

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.OpenMoneyApp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.TransactionWithDetails
import io.openmoney.app.ui.screens.transactions.TransactionsScreen
import io.openmoney.app.ui.theme.OpenMoneyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = OpenMoneyApp::class)
class RtlArabicAndLocalizationE2eTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun arabicSixFormPluralsRenderDistinctCorrectForms() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val cfg = Configuration(app.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("ar"))
        }
        val arRes = app.createConfigurationContext(cfg).resources

        val pluralIds = listOf(
            R.plurals.days_left_fmt,
            R.plurals.entries_count,
            R.plurals.rules_count,
            R.plurals.decimals_count,
            R.plurals.accounts_count,
            R.plurals.transactions_count,
            R.plurals.categories_count,
            R.plurals.subcategories_count,
            R.plurals.budgets_count,
            R.plurals.rows_count,
            R.plurals.duplicates_count,
            R.plurals.skipped_count,
            R.plurals.msg_encrypted_restored,
            R.plurals.msg_balances_exact
        )
        val quantities = listOf(0, 1, 2, 3, 11, 100)
        for (id in pluralIds) {
            val forms = quantities.map { q -> arRes.getQuantityString(id, q, q) }
            assertTrue("All 6 Arabic plural forms must be non-blank for $id", forms.all { it.isNotBlank() })
            // Zero, one, two, and few must be distinct in Arabic for nouns
            assertNotEquals("zero vs one for $id", forms[0], forms[1])
            assertNotEquals("one vs two for $id", forms[1], forms[2])
            assertNotEquals("two vs few for $id", forms[2], forms[3])
        }

        // Card due-in-days has 2 format args (%1$s name, %2$d days)
        val cardForms = quantities.map { q -> arRes.getQuantityString(R.plurals.notif_card_due_in_days_title, q, "Visa", q) }
        assertTrue(cardForms.all { it.contains("Visa") })
        assertNotEquals(cardForms[1], cardForms[2])
        assertNotEquals(cardForms[2], cardForms[3])
    }

    @Test
    fun bidiIsolationAndRtlTransferArrowRenderInCompose() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val usd = CurrencyCatalog.find("USD", emptyList())
        val bidiAmount = MoneyMath.formatBidi(-125_50L, usd, privacyHidden = false, locale = Locale.forLanguageTag("ar"))
        assertTrue("Bidi amount should include isolate marks", bidiAmount.contains('\u2066') && bidiAmount.contains('\u2069'))

        val cash = AccountEntity(id = 1L, name = "Cash", currencyCode = "USD")
        val bank = AccountEntity(id = 2L, name = "Bank", currencyCode = "USD")
        val transfer = TransactionWithDetails(
            transaction = TransactionEntity(
                id = 1L,
                type = TransactionType.TRANSFER,
                accountId = 1L,
                toAccountId = 2L,
                amountMinor = 50_00L,
                toAmountMinor = 50_00L,
                currencyCode = "USD",
                toCurrencyCode = "USD",
                timestamp = System.currentTimeMillis(),
                note = "Move"
            ),
            account = cash,
            toAccount = bank,
            category = null,
            subcategory = null,
            splitItems = emptyList(),
            tags = emptyList()
        )

        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar"))
            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    OpenMoneyTheme {
                        TransactionsScreen(
                            period = PeriodCalculator.currentPeriod(PeriodType.MONTH),
                            transactions = listOf(transfer),
                            accounts = listOf(cash, bank),
                            categories = emptyList(),
                            tags = emptyList(),
                            recurringRules = emptyList(),
                            customCurrencies = emptyList(),
                            baseCurrency = usd,
                            privacyMode = false,
                            onPreviousPeriod = {},
                            onNextPeriod = {},
                            onSelectPeriodType = {},
                            onEditTransaction = {},
                            onConfirmRecurring = {},
                            onSkipRecurring = {}
                        )
                    }
                }
            }

            // RTL transfer arrow renders "Cash ← Bank" instead of LTR "→"
            composeRule.onNodeWithText("Cash ← Bank").assertIsDisplayed()
            assertEquals("ar", Locale.getDefault().language)
        } finally {
            Locale.setDefault(prevLocale)
        }
        assertTrue(app.getString(R.string.uncategorized).isNotBlank())
    }
}
