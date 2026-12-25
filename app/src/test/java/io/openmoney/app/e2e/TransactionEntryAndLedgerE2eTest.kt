package io.openmoney.app.e2e

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.OpenMoneyApp
import io.openmoney.app.R
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.SplitItemEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.TransactionWithDetails
import io.openmoney.app.ui.screens.entry.TransactionEntrySheet
import io.openmoney.app.ui.theme.OpenMoneyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = OpenMoneyApp::class)
class TransactionEntryAndLedgerE2eTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val usdCash = AccountEntity(id = 1L, name = "Cash", currencyCode = "USD", initialBalanceMinor = 500_00L, currentBalanceMinor = 500_00L)
    private val eurBank = AccountEntity(id = 2L, name = "Euro Bank", currencyCode = "EUR", initialBalanceMinor = 200_00L, currentBalanceMinor = 200_00L)
    private val foodCat = CategoryEntity(id = 10L, name = "Food", kind = CategoryKind.EXPENSE, iconKey = "restaurant", colorHex = 0xFFE53935L)
    private val travelCat = CategoryEntity(id = 11L, name = "Travel", kind = CategoryKind.EXPENSE, iconKey = "flight", colorHex = 0xFF1E88E5L)

    private fun tapKey(label: String) {
        composeRule.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
    }

    @Test
    fun calculatorIncompleteVsDivideByZeroAndDoubleClickSaveGuard() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        var saveCount = 0
        var lastSaved: TransactionEntity? = null

        composeRule.setContent {
            OpenMoneyTheme {
                TransactionEntrySheet(
                    initialType = TransactionType.EXPENSE,
                    initialCategoryId = foodCat.id,
                    initialAccountId = usdCash.id,
                    editingTransaction = null,
                    accounts = listOf(usdCash, eurBank),
                    categories = listOf(foodCat, travelCat),
                    tags = emptyList(),
                    customCurrencies = emptyList(),
                    exchangeRates = emptyMap(),
                    baseCurrency = "USD",
                    receiptStorage = app.container.receiptStorage,
                    onCreateTag = { 0L },
                    onSave = { tx, _, _ ->
                        saveCount++
                        lastSaved = tx
                    },
                    onDismiss = {},
                    embedInModalSheet = false
                )
            }
        }

        // Trailing operator "10+" shows incomplete-expression error (NOT divide-by-zero)
        tapKey("1")
        tapKey("0")
        tapKey("+")
        composeRule.onNodeWithText(app.getString(R.string.error_expression_incomplete)).performScrollTo().assertIsDisplayed()

        // Replace operator with "÷0" -> shows divide-by-zero error
        tapKey("÷")
        tapKey("0")
        composeRule.onNodeWithText(app.getString(R.string.error_divide_by_zero)).performScrollTo().assertIsDisplayed()

        // Clear and enter "25", then rapidly tap Save twice -> only 1 save call
        tapKey("C")
        tapKey("2")
        tapKey("5")
        val saveBtn = composeRule.onNodeWithContentDescription(app.getString(R.string.save))
        saveBtn.performScrollTo().performClick()
        saveBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(1, saveCount)
        assertEquals(25_00L, lastSaved?.amountMinor)
    }

    @Test
    fun deleteConfirmationCancelKeepsAndConfirmDeletesOnce() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        var deletedId: Long? = null
        var deleteCalls = 0
        val existing = TransactionWithDetails(
            transaction = TransactionEntity(
                id = 77L,
                type = TransactionType.EXPENSE,
                accountId = usdCash.id,
                categoryId = foodCat.id,
                amountMinor = 15_00L,
                currencyCode = "USD",
                timestamp = System.currentTimeMillis(),
                note = "Lunch"
            ),
            account = usdCash,
            toAccount = null,
            category = foodCat,
            subcategory = null,
            splitItems = emptyList(),
            tags = emptyList()
        )

        composeRule.setContent {
            OpenMoneyTheme {
                TransactionEntrySheet(
                    initialType = TransactionType.EXPENSE,
                    initialCategoryId = foodCat.id,
                    initialAccountId = usdCash.id,
                    editingTransaction = existing,
                    editingTransactionId = existing.transaction.id,
                    accounts = listOf(usdCash),
                    categories = listOf(foodCat),
                    tags = emptyList(),
                    customCurrencies = emptyList(),
                    exchangeRates = emptyMap(),
                    baseCurrency = "USD",
                    receiptStorage = app.container.receiptStorage,
                    onCreateTag = { 0L },
                    onSave = { _, _, _ -> },
                    onDelete = {
                        deleteCalls++
                        deletedId = it
                    },
                    onDismiss = {},
                    embedInModalSheet = false
                )
            }
        }

        // Open delete dialog and cancel
        composeRule.onNodeWithContentDescription(app.getString(R.string.delete)).performClick()
        composeRule.onNodeWithText(app.getString(R.string.confirm_delete_generic_title)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.cancel)).performClick()
        assertEquals(0, deleteCalls)

        // Open again and confirm
        composeRule.onNodeWithContentDescription(app.getString(R.string.delete)).performClick()
        composeRule.onNodeWithText(app.getString(R.string.delete)).performClick()
        composeRule.waitForIdle()
        assertEquals(1, deleteCalls)
        assertEquals(77L, deletedId)
    }

    @Test
    fun debtLinkedEditLocksTypeAndMismatchedCurrencyAccount() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val debtTx = TransactionWithDetails(
            transaction = TransactionEntity(
                id = 88L,
                type = TransactionType.DEBT_OUT,
                accountId = usdCash.id,
                amountMinor = 50_00L,
                currencyCode = "USD",
                personId = 5L,
                timestamp = System.currentTimeMillis(),
                note = "Lent Bob"
            ),
            account = usdCash,
            toAccount = null,
            category = null,
            subcategory = null,
            splitItems = emptyList(),
            tags = emptyList()
        )

        composeRule.setContent {
            OpenMoneyTheme {
                TransactionEntrySheet(
                    initialType = TransactionType.DEBT_OUT,
                    initialCategoryId = null,
                    initialAccountId = usdCash.id,
                    editingTransaction = debtTx,
                    editingTransactionId = debtTx.transaction.id,
                    accounts = listOf(usdCash, eurBank),
                    categories = listOf(foodCat),
                    tags = emptyList(),
                    customCurrencies = emptyList(),
                    exchangeRates = emptyMap(),
                    baseCurrency = "USD",
                    receiptStorage = app.container.receiptStorage,
                    onCreateTag = { 0L },
                    onSave = { _, _, _ -> },
                    onDismiss = {}
                )
            }
        }

        // Debt lock hint is visible, Income/Transfer type switches disabled, EUR account disabled
        composeRule.onNodeWithText(app.getString(R.string.error_debt_account_locked)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.income)).assertIsNotEnabled()
        composeRule.onNodeWithText("Euro Bank (EUR)").assertIsNotEnabled()
    }

    @Test
    fun delayedEditingTransactionEmissionUpdatesExistingIdInsteadOfDuplicating() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        var loadedTx by mutableStateOf<TransactionWithDetails?>(null)
        var savedTx: TransactionEntity? = null

        val targetTx = TransactionWithDetails(
            transaction = TransactionEntity(
                id = 99L,
                type = TransactionType.EXPENSE,
                accountId = usdCash.id,
                categoryId = foodCat.id,
                amountMinor = 42_00L,
                currencyCode = "USD",
                timestamp = System.currentTimeMillis(),
                note = "Original"
            ),
            account = usdCash,
            toAccount = null,
            category = foodCat,
            subcategory = null,
            splitItems = emptyList(),
            tags = emptyList()
        )

        composeRule.setContent {
            OpenMoneyTheme {
                TransactionEntrySheet(
                    initialType = TransactionType.EXPENSE,
                    initialCategoryId = null,
                    initialAccountId = null,
                    editingTransaction = loadedTx,
                    editingTransactionId = 99L,
                    accounts = listOf(usdCash),
                    categories = listOf(foodCat),
                    tags = emptyList(),
                    customCurrencies = emptyList(),
                    exchangeRates = emptyMap(),
                    baseCurrency = "USD",
                    receiptStorage = app.container.receiptStorage,
                    onCreateTag = { 0L },
                    onSave = { tx, _, _ -> savedTx = tx },
                    onDismiss = {},
                    embedInModalSheet = false
                )
            }
        }

        // Before emission arrives, tapping Save must NOT create a duplicate id=0L transaction
        composeRule.onNodeWithContentDescription(app.getString(R.string.save)).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(null, savedTx)

        // Emit loaded transaction and verify fields populate before tapping Save -> updates id=99L with preserved 42_00L
        composeRule.runOnIdle { loadedTx = targetTx }
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("42").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(app.getString(R.string.save)).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(99L, savedTx?.id)
        assertEquals(42_00L, savedTx?.amountMinor)
    }

    @Test
    fun deletedSplitCategoryShowsUncategorizedAndOpensPickerDialog() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val splitTx = TransactionWithDetails(
            transaction = TransactionEntity(
                id = 101L,
                type = TransactionType.EXPENSE,
                accountId = usdCash.id,
                amountMinor = 30_00L,
                currencyCode = "USD",
                isSplit = true,
                timestamp = System.currentTimeMillis(),
                note = "Split test"
            ),
            account = usdCash,
            toAccount = null,
            category = null,
            subcategory = null,
            splitItems = listOf(
                SplitItemEntity(id = 1L, transactionId = 101L, categoryId = -1L, amountMinor = 10_00L),
                SplitItemEntity(id = 2L, transactionId = 101L, categoryId = foodCat.id, amountMinor = 20_00L)
            ),
            tags = emptyList()
        )
        var savedSplits: List<SplitItemEntity> = emptyList()

        composeRule.setContent {
            OpenMoneyTheme {
                TransactionEntrySheet(
                    initialType = TransactionType.EXPENSE,
                    initialCategoryId = null,
                    initialAccountId = usdCash.id,
                    editingTransaction = splitTx,
                    editingTransactionId = 101L,
                    accounts = listOf(usdCash),
                    categories = listOf(foodCat, travelCat),
                    tags = emptyList(),
                    customCurrencies = emptyList(),
                    exchangeRates = emptyMap(),
                    baseCurrency = "USD",
                    receiptStorage = app.container.receiptStorage,
                    onCreateTag = { 0L },
                    onSave = { _, splits, _ -> savedSplits = splits },
                    onDismiss = {},
                    embedInModalSheet = false
                )
            }
        }

        // Deleted split category (-1L) displays Uncategorized chip and opens category picker dialog
        composeRule.onNodeWithText(app.getString(R.string.uncategorized)).performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText(app.getString(R.string.category)).assertIsDisplayed()
        composeRule.onNodeWithText("Travel").performClick()
        composeRule.waitForIdle()

        // Saving succeeds with both split categories valid
        composeRule.onNodeWithText(app.getString(R.string.save)).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(2, savedSplits.size)
        assertTrue(savedSplits.any { it.categoryId == travelCat.id })
        composeRule.onAllNodesWithText("Food").onFirst().assertIsDisplayed()
    }
}
