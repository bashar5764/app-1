package io.openmoney.app.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.MainActivity
import io.openmoney.app.OpenMoneyApp
import io.openmoney.app.R
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = OpenMoneyApp::class)
class MainActivityNavigationE2eTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun preparePrefs() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        runBlocking {
            app.container.preferences.setOnboardingCompleted(true)
            app.container.preferences.clearPin()
        }
    }

    @Test
    fun fiveTabNavigationSettingsBackAndSystemBackToCategories() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val categoriesLabel = app.getString(R.string.tab_categories)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(categoriesLabel).fetchSemanticsNodes().isNotEmpty()
        }

        // Open Settings and press system Back -> closes Settings
        composeRule.onNodeWithContentDescription(app.getString(R.string.settings)).performClick()
        composeRule.onNodeWithText(app.getString(R.string.section_appearance)).assertIsDisplayed()
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(categoriesLabel).onFirst().assertIsDisplayed()

        // Navigate across tabs and confirm system Back returns to Categories
        composeRule.onNodeWithText(app.getString(R.string.tab_accounts)).performClick()
        composeRule.onNodeWithText(app.getString(R.string.net_worth)).assertIsDisplayed()

        composeRule.onNodeWithText(app.getString(R.string.tab_budget)).performClick()
        composeRule.onNodeWithText(app.getString(R.string.budget_empty_hint)).assertIsDisplayed()

        composeRule.onNodeWithText(app.getString(R.string.tab_overview)).performClick()
        composeRule.onNodeWithText(app.getString(R.string.cashflow)).assertIsDisplayed()

        composeRule.onNodeWithText(app.getString(R.string.tab_transactions)).performClick()
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(app.getString(R.string.expenses_mode)).onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText(categoriesLabel).onFirst().assertIsDisplayed()
    }
}
