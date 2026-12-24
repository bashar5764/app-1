package io.openmoney.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.ui.OpenMoneyRoot
import io.openmoney.app.ui.theme.OpenMoneyTheme

class MainActivity : AppCompatActivity() {

    private val quickActionState = mutableStateOf<TransactionType?>(null)
    private val backgroundLockEpoch = mutableIntStateOf(0)
    private var wentToBackground = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result handled silently; RecurringTransactionWorker checks status at run time */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntentAction(intent)

        val container = (application as OpenMoneyApp).container

        setContent {
            // Wait for DataStore's real emission (null until loaded) so we never flash Onboarding or bypass Lock/FLAG_SECURE
            val loadedPrefs by container.preferences.preferencesFlow.collectAsState(initial = null)
            val prefs = loadedPrefs

            // Dynamically apply/clear FLAG_SECURE for screenshot & recents protection
            LaunchedEffect(prefs?.screenSecurityEnabled) {
                if (prefs?.screenSecurityEnabled == true) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else if (prefs != null) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            if (prefs == null) {
                OpenMoneyTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {}
                }
            } else {
                OpenMoneyTheme(
                    themeMode = prefs.themeMode,
                    dynamicColor = prefs.dynamicColor
                ) {
                    OpenMoneyRoot(
                        container = container,
                        prefs = prefs,
                        pendingQuickAction = quickActionState.value,
                        backgroundLockEpoch = backgroundLockEpoch.intValue,
                        onConsumeQuickAction = { quickActionState.value = null },
                        onApplyLanguage = { tag -> applyAppLanguage(tag) },
                        onRequestBiometricUnlock = { onSuccess -> launchBiometricPrompt(onSuccess) },
                        onRequestNotificationPermission = { requestNotificationPermissionIfNeeded() }
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            wentToBackground = true
        }
    }

    override fun onStart() {
        super.onStart()
        if (wentToBackground) {
            wentToBackground = false
            backgroundLockEpoch.intValue++
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntentAction(intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun handleIntentAction(intent: Intent?) {
        when (intent?.action) {
            ACTION_QUICK_EXPENSE -> quickActionState.value = TransactionType.EXPENSE
            ACTION_QUICK_INCOME -> quickActionState.value = TransactionType.INCOME
            ACTION_QUICK_TRANSFER -> quickActionState.value = TransactionType.TRANSFER
        }
    }

    private fun applyAppLanguage(tag: String) {
        val localeList = if (tag == "system") {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
        AppCompatDelegate.setApplicationLocales(localeList)
    }

    private fun launchBiometricPrompt(onSuccess: () -> Unit) {
        val biometricManager = BiometricManager.from(this)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        if (biometricManager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            return
        }
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.app_name))
            .setSubtitle(getString(R.string.unlock_with_biometrics))
            .setNegativeButtonText(getString(R.string.cancel))
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(info)
    }

    companion object {
        const val ACTION_QUICK_EXPENSE = "io.openmoney.app.ACTION_QUICK_EXPENSE"
        const val ACTION_QUICK_INCOME = "io.openmoney.app.ACTION_QUICK_INCOME"
        const val ACTION_QUICK_TRANSFER = "io.openmoney.app.ACTION_QUICK_TRANSFER"
    }
}
