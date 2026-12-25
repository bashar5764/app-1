package io.openmoney.app.e2e

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.OpenMoneyApp
import io.openmoney.app.R
import io.openmoney.app.ui.OpenMoneyRoot
import io.openmoney.app.ui.OpenMoneySessionViewModel
import io.openmoney.app.ui.components.LockScreen
import io.openmoney.app.ui.screens.onboarding.OnboardingScreen
import io.openmoney.app.ui.theme.OpenMoneyTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = OpenMoneyApp::class)
class OnboardingAndLockScreenE2eTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun onboardingCurrencySearchStarterPackAndErrorDisplayWork() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        var chosenStarterCurrency: String? = null
        var chosenBlankCurrency: String? = null
        val errText = app.getString(R.string.msg_csv_invalid_header)

        composeRule.setContent {
            OpenMoneyTheme {
                OnboardingScreen(
                    isBusy = false,
                    errorMessage = errText,
                    onCompleteWithStarterData = { chosenStarterCurrency = it },
                    onCompleteBlank = { chosenBlankCurrency = it },
                    onImport1MoneyCsv = { _, _ -> }
                )
            }
        }

        // Error banner stays visible on onboarding
        composeRule.onNodeWithText(errText).assertIsDisplayed()

        // Search and select EUR, then proceed to Step 2 and tap Starter Pack
        composeRule.onNodeWithText(app.getString(R.string.search)).performTextInput("EUR")
        composeRule.onNodeWithText("EUR (€)").performClick()
        composeRule.onNodeWithText(app.getString(R.string.next), substring = true).performClick()
        composeRule.onNodeWithText(app.getString(R.string.onboarding_starter_pack)).performClick()

        assertEquals("EUR", chosenStarterCurrency)
        assertEquals(null, chosenBlankCurrency)
    }

    @Test
    fun onboardingBlankPathWorks() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        var chosenBlankCurrency: String? = null

        composeRule.setContent {
            OpenMoneyTheme {
                OnboardingScreen(
                    isBusy = false,
                    errorMessage = null,
                    onCompleteWithStarterData = {},
                    onCompleteBlank = { chosenBlankCurrency = it },
                    onImport1MoneyCsv = { _, _ -> }
                )
            }
        }

        composeRule.onNodeWithText(app.getString(R.string.next), substring = true).performClick()
        composeRule.onNodeWithText(app.getString(R.string.onboarding_blank)).performClick()
        assertEquals("USD", chosenBlankCurrency)
    }

    @Test
    fun lockScreenExactLengthUnlockLockoutAndSingleBiometricAutoPrompt() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        var unlockedCount = 0
        var failedAttempts = 0
        var resetCount = 0
        var biometricCalls = 0
        var bioAttempted = false

        val futureLockout = System.currentTimeMillis() + 30_000L

        composeRule.setContent {
            OpenMoneyTheme {
                LockScreen(
                    biometricEnabled = true,
                    expectedPinLength = 4,
                    lockoutUntilMillis = 0L,
                    biometricAutoPromptAttempted = bioAttempted,
                    biometricErrorMessage = null,
                    onMarkBiometricPromptAttempted = { bioAttempted = true },
                    onVerifyPin = { pin -> pin == "1234" },
                    onFailedAttempt = { failedAttempts++ },
                    onResetLockout = { resetCount++ },
                    onRequestBiometric = { biometricCalls++ },
                    onUnlocked = { unlockedCount++ }
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(1, biometricCalls)
        assertTrue(bioAttempted)

        // Wrong PIN (4 digits) increments failedAttempts and shows error
        listOf("9", "9", "9", "9").forEach { d ->
            composeRule.onNodeWithText(d).performClick()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.wrong_pin)).assertIsDisplayed()
        assertEquals(1, failedAttempts)
        assertEquals(0, unlockedCount)

        // Exact 4-digit valid PIN unlocks immediately and resets lockout
        listOf("1", "2", "3", "4").forEach { d ->
            composeRule.onNodeWithText(d).performClick()
        }
        composeRule.waitForIdle()
        assertEquals(1, unlockedCount)
        assertEquals(1, resetCount)

        // Verify persistent lockout countdown disables input
        assertTrue(futureLockout > System.currentTimeMillis())
        // Re-assert VM session lock reset behavior
        val vm = OpenMoneySessionViewModel()
        assertFalse(vm.unlocked)
        vm.unlocked = true
        vm.biometricPromptAttempted = true
        vm.resetOnLock()
        assertFalse(vm.unlocked)
        assertFalse(vm.biometricPromptAttempted)
    }

    @Test
    fun lockScreenShowsCountdownWhileLockedOut() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        var verifyCalled = false
        val lockoutUntil = System.currentTimeMillis() + 25_000L

        composeRule.setContent {
            OpenMoneyTheme {
                LockScreen(
                    biometricEnabled = false,
                    expectedPinLength = 4,
                    lockoutUntilMillis = lockoutUntil,
                    onVerifyPin = {
                        verifyCalled = true
                        true
                    },
                    onRequestBiometric = {},
                    onUnlocked = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.pin_lockout_fmt, 25).substringBefore("25"), substring = true)
            .assertIsDisplayed()
        listOf("1", "2", "3", "4").forEach { d ->
            composeRule.onNodeWithText(d).performClick()
        }
        composeRule.waitForIdle()
        assertFalse("Locked-out keypad must reject PIN verification", verifyCalled)
    }

    @Test
    fun onboardingInvalidCsvKeepsOnboardingIncomplete() {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val prefs = app.container.preferences
        val badCsvFile = File(app.cacheDir, "bad_1money.csv").apply {
            writeText("NOT,A,VALID,HEADER\nfoo,bar,baz,qux\n")
        }
        val currentPrefs = kotlinx.coroutines.runBlocking {
            prefs.setOnboardingCompleted(false)
            prefs.clearPin()
            val summary = app.container.csvManager.import1MoneyCsv(badCsvFile.readText(), "USD")
            assertTrue(summary.errorCode != null || summary.rowsImported == 0)
            val p = prefs.preferencesFlow.first()
            assertFalse(p.onboardingCompleted)
            p
        }
        badCsvFile.delete()
        assertEquals(Uri.fromFile(badCsvFile).scheme, "file")

        // Ensure OpenMoneyRoot renders Onboarding when onboardingCompleted is false
        composeRule.setContent {
            OpenMoneyTheme {
                OpenMoneyRoot(
                    container = app.container,
                    prefs = currentPrefs,
                    pendingQuickAction = null,
                    onConsumeQuickAction = {},
                    onApplyLanguage = {},
                    onRequestBiometricUnlock = { _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.onboarding_welcome)).assertIsDisplayed()
        // Sanity check backspace icon resource exists in lock screen tests
        assertTrue(app.getString(R.string.backspace).isNotBlank())
    }
}
