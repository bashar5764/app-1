package io.openmoney.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.FileProvider
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.viewmodel.compose.viewModel
import io.openmoney.app.AppContainer
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.period.DatePeriod
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.core.prefs.UserPreferences
import io.openmoney.app.core.security.PinHasher
import io.openmoney.app.data.backup.BackupError
import io.openmoney.app.data.backup.BackupRestoreException
import io.openmoney.app.data.backup.CsvImportError
import io.openmoney.app.data.backup.PdfLabels
import io.openmoney.app.data.backup.PdfReportGenerator
import io.openmoney.app.data.local.AccountType
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.SeedData
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.BudgetProgress
import io.openmoney.app.data.repository.CategoryBreakdownItem
import io.openmoney.app.data.repository.ReceiptStorage
import io.openmoney.app.data.repository.TrendBucket
import io.openmoney.app.ui.components.LockScreen
import io.openmoney.app.ui.screens.accounts.AccountsScreen
import io.openmoney.app.ui.screens.budget.BudgetScreen
import io.openmoney.app.ui.screens.categories.CategoriesScreen
import io.openmoney.app.ui.screens.entry.TransactionEntrySheet
import io.openmoney.app.ui.screens.onboarding.OnboardingScreen
import io.openmoney.app.ui.screens.overview.OverviewScreen
import io.openmoney.app.ui.screens.settings.SettingsScreen
import io.openmoney.app.ui.screens.transactions.TransactionsScreen
import io.openmoney.app.widget.BalanceSummaryWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.Locale

private enum class MainTab(val titleRes: Int) {
    ACCOUNTS(R.string.tab_accounts),
    CATEGORIES(R.string.tab_categories),
    TRANSACTIONS(R.string.tab_transactions),
    BUDGET(R.string.tab_budget),
    OVERVIEW(R.string.tab_overview)
}

private val DatePeriodSaver = listSaver<DatePeriod, String>(
    save = { period -> listOf(period.type.name, period.startDate.toString(), period.endDate.toString()) },
    restore = { saved ->
        if (saved.size < 3) {
            PeriodCalculator.currentPeriod(PeriodType.MONTH)
        } else {
            val type = runCatching { PeriodType.valueOf(saved[0]) }.getOrDefault(PeriodType.MONTH)
            val start = runCatching { LocalDate.parse(saved[1]) }.getOrNull()
            val end = runCatching { LocalDate.parse(saved[2]) }.getOrNull()
            if (start != null && end != null) DatePeriod(type, start, end)
            else PeriodCalculator.currentPeriod(PeriodType.MONTH)
        }
    }
)

@Immutable
private data class DerivedFinanceMetrics(
    val netWorthBaseMinor: Long = 0L,
    val perCurrencyTotals: Map<String, Long> = emptyMap(),
    val missingRateCurrencies: Set<String> = emptySet(),
    val expenseBreakdown: List<CategoryBreakdownItem> = emptyList(),
    val incomeBreakdown: List<CategoryBreakdownItem> = emptyList(),
    val periodIncome: Long = 0L,
    val periodExpense: Long = 0L,
    val budgetProgressList: List<BudgetProgress> = emptyList(),
    val sixMonthTrends: List<TrendBucket> = emptyList()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenMoneyRoot(
    container: AppContainer,
    prefs: UserPreferences,
    pendingQuickAction: TransactionType?,
    backgroundLockEpoch: Int = 0,
    onConsumeQuickAction: () -> Unit,
    onApplyLanguage: (String) -> Unit,
    onRequestBiometricUnlock: (onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
    onRequestNotificationPermission: () -> Unit = {},
    onSuppressNextBackgroundLock: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val uncategorizedLabel = stringResource(R.string.uncategorized)
    val sessionVm: OpenMoneySessionViewModel = viewModel()

    var biometricErrorMessage by remember { mutableStateOf<String?>(null) }

    fun showMessage(msg: String) {
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    fun showError(error: Throwable) {
        val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        showMessage(context.getString(R.string.action_failed, detail))
    }

    fun mapBackupError(error: Throwable): String {
        val backupErr = (error as? BackupRestoreException)?.errorCode
        return when (backupErr) {
            BackupError.INVALID_FORMAT -> context.getString(R.string.msg_backup_invalid_format)
            BackupError.UNSUPPORTED_VERSION -> context.getString(R.string.msg_backup_unsupported_version)
            BackupError.CORRUPTED_DATA -> context.getString(R.string.msg_backup_corrupted)
            BackupError.WRONG_PASSWORD -> context.getString(R.string.msg_backup_wrong_password)
            BackupError.FILE_TOO_LARGE -> context.getString(R.string.msg_backup_too_large)
            null -> context.getString(R.string.msg_backup_invalid_format)
        }
    }

    fun mapCsvError(code: CsvImportError?): String = when (code) {
        CsvImportError.EMPTY_FILE -> context.getString(R.string.msg_csv_empty)
        CsvImportError.INVALID_HEADER -> context.getString(R.string.msg_csv_invalid_header)
        CsvImportError.UNCLOSED_QUOTE -> context.getString(R.string.msg_csv_unclosed_quote)
        null -> context.getString(R.string.msg_csv_no_rows_imported)
    }

    fun refreshWidgets() {
        scope.launch {
            runCatching { BalanceSummaryWidget().updateAll(context) }
        }
    }

    // App lock state (process-memory only: survives rotation, resets on background/process death)
    LaunchedEffect(backgroundLockEpoch) {
        if (backgroundLockEpoch > 0 && prefs.isPinLockEnabled) {
            sessionVm.resetOnLock()
            biometricErrorMessage = null
        }
    }

    // Process due recurring rules on launch and update home-screen widgets
    LaunchedEffect(prefs.onboardingCompleted) {
        if (prefs.onboardingCompleted) {
            try {
                withContext(Dispatchers.IO) {
                    container.financeRepository.processDueRecurringRules()
                }
                refreshWidgets()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                showError(e)
            }
        }
    }

    // Gate 1: PIN / Biometric Lock Screen
    if (prefs.isPinLockEnabled && !sessionVm.unlocked) {
        LockScreen(
            biometricEnabled = prefs.biometricEnabled,
            expectedPinLength = prefs.pinLength,
            lockoutUntilMillis = prefs.pinLockoutUntilMillis,
            biometricAutoPromptAttempted = sessionVm.biometricPromptAttempted,
            biometricErrorMessage = biometricErrorMessage,
            onMarkBiometricPromptAttempted = { sessionVm.biometricPromptAttempted = true },
            onVerifyPin = { pin -> PinHasher.verifyPin(pin, prefs.pinHash, prefs.pinSalt) },
            onFailedAttempt = { container.preferences.recordFailedPinAttempt() },
            onResetLockout = { container.preferences.resetPinLockout() },
            onRequestBiometric = {
                biometricErrorMessage = null
                onRequestBiometricUnlock(
                    {
                        biometricErrorMessage = null
                        sessionVm.unlocked = true
                    },
                    { errMsg -> biometricErrorMessage = errMsg }
                )
            },
            onUnlocked = {
                biometricErrorMessage = null
                sessionVm.unlocked = true
            }
        )
        return
    }

    // Gate 2: First-Launch 2-Step Onboarding
    var onboardingBusy by remember { mutableStateOf(false) }
    var onboardingError by rememberSaveable { mutableStateOf<String?>(null) }
    if (!prefs.onboardingCompleted) {
        OnboardingScreen(
            isBusy = onboardingBusy,
            errorMessage = onboardingError,
            onSuppressNextBackgroundLock = onSuppressNextBackgroundLock,
            onCompleteWithStarterData = { baseCurr ->
                if (onboardingBusy) return@OnboardingScreen
                onboardingBusy = true
                onboardingError = null
                scope.launch {
                    try {
                        val isArabic = locale.language == "ar"
                        val defAcc = withContext(Dispatchers.IO) {
                            SeedData.populateDefaults(container.database, baseCurr, isArabic)
                        }
                        container.preferences.setBaseCurrency(baseCurr)
                        if (defAcc > 0L) container.preferences.setDefaultAccountId(defAcc)
                        container.preferences.setOnboardingCompleted(true)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        onboardingError = context.getString(R.string.action_failed, e.message ?: e.javaClass.simpleName)
                    } finally {
                        onboardingBusy = false
                    }
                }
            },
            onCompleteBlank = { baseCurr ->
                if (onboardingBusy) return@OnboardingScreen
                onboardingBusy = true
                onboardingError = null
                scope.launch {
                    try {
                        container.preferences.setBaseCurrency(baseCurr)
                        container.preferences.setOnboardingCompleted(true)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        onboardingError = context.getString(R.string.action_failed, e.message ?: e.javaClass.simpleName)
                    } finally {
                        onboardingBusy = false
                    }
                }
            },
            onImport1MoneyCsv = { baseCurr, uri ->
                if (onboardingBusy) return@OnboardingScreen
                onboardingBusy = true
                onboardingError = null
                scope.launch {
                    try {
                        val summary = withContext(Dispatchers.IO) {
                            val text = context.contentResolver.openInputStream(uri)
                                ?.bufferedReader()
                                ?.use { it.readText() }
                                ?: return@withContext null
                            container.csvManager.import1MoneyCsv(text, baseCurr)
                        }
                        if (summary == null) {
                            onboardingError = context.getString(R.string.msg_csv_empty)
                        } else if (summary.errorCode != null || summary.rowsImported == 0) {
                            onboardingError = mapCsvError(summary.errorCode)
                        } else {
                            container.preferences.setBaseCurrency(baseCurr)
                            container.preferences.setOnboardingCompleted(true)
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        onboardingError = context.getString(R.string.action_failed, e.message ?: e.javaClass.simpleName)
                    } finally {
                        onboardingBusy = false
                    }
                }
            }
        )
        return
    }

    // Observe all live Room streams
    val accounts by container.financeRepository.observeAllAccounts().collectAsState(initial = emptyList())
    val categories by container.financeRepository.observeAllCategories().collectAsState(initial = emptyList())
    val tags by container.financeRepository.observeAllTags().collectAsState(initial = emptyList())
    val transactionsOrNull by container.financeRepository.observeAllTransactionsWithDetails().collectAsState(initial = null)
    val transactionsLoaded = transactionsOrNull != null
    val transactions = transactionsOrNull.orEmpty()
    val budgets by container.financeRepository.observeActiveBudgets().collectAsState(initial = emptyList())
    val recurringRules by container.financeRepository.observeRecurringRules().collectAsState(initial = emptyList())
    val customCurrencies by container.financeRepository.observeCustomCurrencies().collectAsState(initial = emptyList())
    val exchangeRatesMap by container.financeRepository.observeExchangeRatesMap().collectAsState(initial = emptyMap())
    val exchangeRatesList by container.financeRepository.observeExchangeRatesList().collectAsState(initial = emptyList())
    val persons by container.financeRepository.observePersonsWithBalance().collectAsState(initial = emptyList())

    val baseCurrency = remember(prefs.baseCurrency, customCurrencies) {
        CurrencyCatalog.find(prefs.baseCurrency, customCurrencies)
    }

    var selectedTabIndex by rememberSaveable { mutableIntStateOf(MainTab.CATEGORIES.ordinal) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var isExportingPdf by remember { mutableStateOf(false) }

    var activePeriod by rememberSaveable(prefs.monthStartDay, stateSaver = DatePeriodSaver) {
        mutableStateOf(PeriodCalculator.currentPeriod(PeriodType.MONTH, monthStartDay = prefs.monthStartDay))
    }

    // Transaction Entry Sheet state (saveable across rotation / config changes)
    var showEntrySheet by rememberSaveable { mutableStateOf(false) }
    var entryInitialTypeName by rememberSaveable { mutableStateOf(TransactionType.EXPENSE.name) }
    var entryInitialCategoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var entryInitialAccountId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingTransactionId by rememberSaveable { mutableStateOf<Long?>(null) }

    val entryInitialType = remember(entryInitialTypeName) {
        runCatching { TransactionType.valueOf(entryInitialTypeName) }.getOrDefault(TransactionType.EXPENSE)
    }
    val editingTransaction = remember(editingTransactionId, transactions) {
        editingTransactionId?.let { id -> transactions.firstOrNull { it.transaction.id == id } }
    }

    // If an edited transaction disappeared (e.g. deleted from another path), close sheet cleanly
    LaunchedEffect(transactionsLoaded, showEntrySheet, editingTransactionId, editingTransaction) {
        if (transactionsLoaded && showEntrySheet && editingTransactionId != null && editingTransaction == null) {
            showEntrySheet = false
            editingTransactionId = null
        }
    }

    // Handle widget / launcher shortcut deep links
    LaunchedEffect(pendingQuickAction) {
        if (pendingQuickAction != null) {
            showSettings = false
            entryInitialTypeName = pendingQuickAction.name
            entryInitialCategoryId = null
            entryInitialAccountId = prefs.defaultAccountId.takeIf { it > 0L }
            editingTransactionId = null
            showEntrySheet = true
            onConsumeQuickAction()
        }
    }

    // Offload O(N) analytics & multi-currency aggregations to Dispatchers.Default
    val metrics by produceState(
        initialValue = DerivedFinanceMetrics(),
        accounts,
        categories,
        transactions,
        budgets,
        activePeriod,
        prefs.baseCurrency,
        prefs.monthStartDay,
        exchangeRatesMap,
        customCurrencies,
        uncategorizedLabel,
        locale
    ) {
        value = withContext(Dispatchers.Default) {
            val repo = container.financeRepository
            val netWorth = repo.computeTotalNetWorthBaseMinor(accounts, prefs.baseCurrency, exchangeRatesMap, customCurrencies)
            val perCurr = repo.computePerCurrencyTotals(accounts)
            val missingRates = repo.computeMissingRateCurrencies(accounts, transactions, prefs.baseCurrency, exchangeRatesMap)
            val expBreak = repo.computeCategoryBreakdown(
                transactions = transactions,
                categories = categories,
                kind = CategoryKind.EXPENSE,
                period = activePeriod,
                baseCurrency = prefs.baseCurrency,
                rates = exchangeRatesMap,
                customCurrencies = customCurrencies,
                uncategorizedLabel = uncategorizedLabel
            )
            val incBreak = repo.computeCategoryBreakdown(
                transactions = transactions,
                categories = categories,
                kind = CategoryKind.INCOME,
                period = activePeriod,
                baseCurrency = prefs.baseCurrency,
                rates = exchangeRatesMap,
                customCurrencies = customCurrencies,
                uncategorizedLabel = uncategorizedLabel
            )
            val (inc, exp) = repo.computeCashFlowTotals(
                transactions, activePeriod, prefs.baseCurrency, exchangeRatesMap, customCurrencies
            )
            val budgetProg = repo.computeBudgetProgressList(
                budgets, transactions, categories, exchangeRatesMap, customCurrencies, prefs.baseCurrency, prefs.monthStartDay
            )
            val trends = repo.computeSixMonthTrends(
                transactions = transactions,
                baseCurrency = prefs.baseCurrency,
                rates = exchangeRatesMap,
                customCurrencies = customCurrencies,
                monthStartDay = prefs.monthStartDay,
                locale = locale
            )
            DerivedFinanceMetrics(
                netWorthBaseMinor = netWorth,
                perCurrencyTotals = perCurr,
                missingRateCurrencies = missingRates,
                expenseBreakdown = expBreak,
                incomeBreakdown = incBreak,
                periodIncome = inc,
                periodExpense = exp,
                budgetProgressList = budgetProg,
                sixMonthTrends = trends
            )
        }
    }

    if (showSettings) {
        BackHandler { showSettings = false }
        Box(modifier = Modifier.fillMaxSize()) {
            SettingsScreen(
                prefs = prefs,
                accounts = accounts,
                categories = categories,
                exchangeRates = exchangeRatesList,
                customCurrencies = customCurrencies,
                recurringRules = recurringRules,
                onBack = { showSettings = false },
                onSuppressNextBackgroundLock = onSuppressNextBackgroundLock,
                onShowMessage = ::showMessage,
                onVerifyCurrentPin = { pin ->
                    withContext(Dispatchers.Default) {
                        PinHasher.verifyPin(pin, prefs.pinHash, prefs.pinSalt)
                    }
                },
                onSetThemeMode = { scope.launch { container.preferences.setThemeMode(it) } },
                onSetDynamicColor = { scope.launch { container.preferences.setDynamicColor(it) } },
                onSetLanguage = { tag ->
                    scope.launch {
                        container.preferences.setLanguageTag(tag)
                        onApplyLanguage(tag)
                    }
                },
                onSetBaseCurrency = { code ->
                    scope.launch {
                        container.preferences.setBaseCurrency(code)
                        refreshWidgets()
                    }
                },
                onSetMonthStartDay = { day ->
                    scope.launch {
                        container.preferences.setMonthStartDay(day)
                        refreshWidgets()
                    }
                },
                onSaveExchangeRate = { from, to, rate ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                container.financeRepository.saveExchangeRate(from, to, rate)
                            }
                            refreshWidgets()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onDeleteExchangeRate = { rate ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                container.financeRepository.deleteExchangeRate(rate)
                            }
                            refreshWidgets()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onSaveCustomCurrency = { code, name, sym, dec ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                container.financeRepository.saveCustomCurrency(code, name, sym, dec)
                            }
                            refreshWidgets()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onDeleteCustomCurrency = { code ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                container.financeRepository.deleteCustomCurrency(code)
                            }
                            refreshWidgets()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onSaveRecurringRule = { rule ->
                    onRequestNotificationPermission()
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                container.financeRepository.saveRecurringRule(rule)
                            }
                            refreshWidgets()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onDeleteRecurringRule = { rule ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                container.financeRepository.deleteRecurringRule(rule)
                            }
                            refreshWidgets()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onSetPin = { pin ->
                    scope.launch {
                        try {
                            val rec = withContext(Dispatchers.Default) { PinHasher.hashPin(pin) }
                            container.preferences.setPin(rec.hashBase64, rec.saltBase64, pin.length)
                            container.preferences.resetPinLockout()
                            sessionVm.unlocked = true
                            showMessage(context.getString(R.string.msg_pin_updated))
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onRemovePin = {
                    scope.launch {
                        try {
                            container.preferences.clearPin()
                            container.preferences.resetPinLockout()
                            showMessage(context.getString(R.string.msg_pin_removed))
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onSetBiometric = { enabled -> scope.launch { container.preferences.setBiometricEnabled(enabled) } },
                onSetPrivacyMode = { enabled ->
                    scope.launch {
                        container.preferences.setPrivacyMode(enabled)
                        refreshWidgets()
                    }
                },
                onSetScreenSecurity = { enabled -> scope.launch { container.preferences.setScreenSecurity(enabled) } },
                onExportJson = { uri ->
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) {
                                val data = container.backupManager.exportJsonString()
                                val stream = context.contentResolver.openOutputStream(uri) ?: return@withContext false
                                stream.use { it.write(data.toByteArray(Charsets.UTF_8)) }
                                true
                            }
                            showMessage(
                                context.getString(if (ok) R.string.msg_json_saved else R.string.msg_save_failed)
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showMessage(context.getString(R.string.msg_save_failed))
                        }
                    }
                },
                onImportJson = { uri ->
                    scope.launch {
                        try {
                            val summary = withContext(Dispatchers.IO) {
                                val text = context.contentResolver.openInputStream(uri)
                                    ?.bufferedReader()
                                    ?.use { it.readText() }
                                    ?: throw BackupRestoreException(BackupError.INVALID_FORMAT, "Could not open backup")
                                container.backupManager.restoreFromJsonString(text)
                            }
                            refreshWidgets()
                            showMessage(
                                context.getString(
                                    R.string.msg_json_restored,
                                    context.resources.getQuantityString(
                                        R.plurals.accounts_count,
                                        summary.accountsRestored,
                                        summary.accountsRestored
                                    ),
                                    context.resources.getQuantityString(
                                        R.plurals.transactions_count,
                                        summary.transactionsRestored,
                                        summary.transactionsRestored
                                    )
                                )
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showMessage(mapBackupError(e))
                        }
                    }
                },
                onExportEncrypted = { uri, pw ->
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) {
                                val bytes = container.backupManager.exportEncryptedBytes(pw)
                                val stream = context.contentResolver.openOutputStream(uri) ?: return@withContext false
                                stream.use { it.write(bytes) }
                                true
                            }
                            showMessage(
                                context.getString(if (ok) R.string.msg_encrypted_saved else R.string.msg_save_failed)
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showMessage(context.getString(R.string.msg_save_failed))
                        }
                    }
                },
                onImportEncrypted = { uri, pw ->
                    scope.launch {
                        try {
                            val summary = withContext(Dispatchers.IO) {
                                val bytes = context.contentResolver.openInputStream(uri)
                                    ?.use { it.readBytes() }
                                    ?: throw BackupRestoreException(BackupError.INVALID_FORMAT, "Could not open backup")
                                container.backupManager.restoreFromEncryptedBytes(bytes, pw)
                            }
                            refreshWidgets()
                            showMessage(
                                context.resources.getQuantityString(
                                    R.plurals.msg_encrypted_restored,
                                    summary.transactionsRestored,
                                    summary.transactionsRestored
                                )
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showMessage(mapBackupError(e))
                        }
                    }
                },
                onExportSqlite = { uri ->
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) {
                                val stream = context.contentResolver.openOutputStream(uri) ?: return@withContext false
                                stream.use { out -> container.backupManager.exportRawSqlite(out) }
                            }
                            showMessage(
                                context.getString(if (ok) R.string.msg_sqlite_saved else R.string.msg_save_failed)
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showMessage(context.getString(R.string.msg_save_failed))
                        }
                    }
                },
                onExportCsv = { uri ->
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) {
                                val csv = container.csvManager.exportOpenMoneyCsv(customCurrencies)
                                val stream = context.contentResolver.openOutputStream(uri) ?: return@withContext false
                                stream.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                                true
                            }
                            showMessage(
                                context.getString(if (ok) R.string.msg_csv_exported else R.string.msg_save_failed)
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showMessage(context.getString(R.string.msg_save_failed))
                        }
                    }
                },
                onImportCsv = { uri ->
                    scope.launch {
                        try {
                            val summary = withContext(Dispatchers.IO) {
                                val text = context.contentResolver.openInputStream(uri)
                                    ?.bufferedReader()
                                    ?.use { it.readText() }
                                    ?: return@withContext null
                                container.csvManager.importCsvAutoDetect(text, prefs.baseCurrency, customCurrencies)
                            }
                            refreshWidgets()
                            when {
                                summary == null -> showMessage(context.getString(R.string.msg_csv_empty))
                                summary.errorCode != null -> showMessage(mapCsvError(summary.errorCode))
                                else -> showMessage(
                                    context.getString(
                                        R.string.msg_csv_imported,
                                        context.resources.getQuantityString(
                                            R.plurals.rows_count,
                                            summary.rowsImported,
                                            summary.rowsImported
                                        ),
                                        context.resources.getQuantityString(
                                            R.plurals.duplicates_count,
                                            summary.duplicatesSkipped,
                                            summary.duplicatesSkipped
                                        ),
                                        context.resources.getQuantityString(
                                            R.plurals.skipped_count,
                                            summary.rowsSkipped,
                                            summary.rowsSkipped
                                        )
                                    )
                                )
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onImport1MoneyCsv = { uri ->
                    scope.launch {
                        try {
                            val summary = withContext(Dispatchers.IO) {
                                val text = context.contentResolver.openInputStream(uri)
                                    ?.bufferedReader()
                                    ?.use { it.readText() }
                                    ?: return@withContext null
                                container.csvManager.import1MoneyCsv(text, prefs.baseCurrency, customCurrencies)
                            }
                            refreshWidgets()
                            when {
                                summary == null -> showMessage(context.getString(R.string.msg_csv_empty))
                                summary.errorCode != null -> showMessage(mapCsvError(summary.errorCode))
                                else -> showMessage(
                                    context.getString(
                                        R.string.msg_1money_imported,
                                        context.resources.getQuantityString(
                                            R.plurals.transactions_count,
                                            summary.rowsImported,
                                            summary.rowsImported
                                        ),
                                        context.resources.getQuantityString(
                                            R.plurals.accounts_count,
                                            summary.accountsCreated,
                                            summary.accountsCreated
                                        ),
                                        context.resources.getQuantityString(
                                            R.plurals.categories_count,
                                            summary.categoriesCreated,
                                            summary.categoriesCreated
                                        )
                                    )
                                )
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onConfigureAutoBackup = { uri, enabled, retention ->
                    scope.launch {
                        try {
                            container.preferences.setAutoBackupConfig(uri, enabled, retention)
                            showMessage(
                                if (enabled) context.getString(R.string.auto_backup_active_fmt, retention)
                                else context.getString(R.string.auto_backup_not_set)
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onRecalculateBalances = {
                    scope.launch {
                        try {
                            val report = withContext(Dispatchers.IO) { container.ledgerRepository.recalculateBalances() }
                            refreshWidgets()
                            showMessage(
                                if (report.accountsFixed == 0) {
                                    context.resources.getQuantityString(
                                        R.plurals.msg_balances_exact,
                                        report.accountsChecked,
                                        report.accountsChecked
                                    )
                                } else {
                                    context.getString(
                                        R.string.msg_balances_repaired,
                                        report.accountsFixed,
                                        context.resources.getQuantityString(
                                            R.plurals.accounts_count,
                                            report.accountsChecked,
                                            report.accountsChecked
                                        )
                                    )
                                }
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                }
            )
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
            )
        }
        return
    }

    BackHandler(enabled = !showSettings && selectedTabIndex != MainTab.CATEGORIES.ordinal) {
        selectedTabIndex = MainTab.CATEGORIES.ordinal
    }

    val currentTab = MainTab.entries[selectedTabIndex]
    val saveableStateHolder = rememberSaveableStateHolder()
    val useNavigationRail = LocalConfiguration.current.screenWidthDp >= 600
    val navIcons = listOf(
        Icons.Rounded.AccountBalanceWallet,
        Icons.Rounded.GridView,
        Icons.AutoMirrored.Rounded.ReceiptLong,
        Icons.Rounded.Savings,
        Icons.Rounded.PieChart
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(currentTab.titleRes)) },
                actions = {
                    IconButton(onClick = {
                        scope.launch {
                            container.preferences.togglePrivacyMode()
                            refreshWidgets()
                        }
                    }) {
                        Icon(
                            imageVector = if (prefs.privacyMode) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = stringResource(R.string.privacy_mode)
                        )
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.settings))
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                entryInitialTypeName = TransactionType.EXPENSE.name
                entryInitialCategoryId = null
                entryInitialAccountId = prefs.defaultAccountId.takeIf { it > 0L }
                editingTransactionId = null
                showEntrySheet = true
            }) {
                Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.add))
            }
        },
        bottomBar = {
            if (!useNavigationRail) {
                NavigationBar {
                    MainTab.entries.forEachIndexed { idx, tab ->
                        NavigationBarItem(
                            selected = selectedTabIndex == idx,
                            onClick = { selectedTabIndex = idx },
                            icon = { Icon(navIcons[idx], contentDescription = null) },
                            label = {
                                Text(
                                    text = stringResource(tab.titleRes),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (useNavigationRail) {
                NavigationRail(modifier = Modifier.fillMaxHeight()) {
                    MainTab.entries.forEachIndexed { idx, tab ->
                        NavigationRailItem(
                            selected = selectedTabIndex == idx,
                            onClick = { selectedTabIndex = idx },
                            icon = { Icon(navIcons[idx], contentDescription = null) },
                            label = {
                                Text(
                                    text = stringResource(tab.titleRes),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                saveableStateHolder.SaveableStateProvider(currentTab.name) {
                    when (currentTab) {
                        MainTab.ACCOUNTS -> AccountsScreen(
                            accounts = accounts,
                            persons = persons,
                            totalNetWorthBaseMinor = metrics.netWorthBaseMinor,
                            perCurrencyTotals = metrics.perCurrencyTotals,
                            missingRateCurrencies = metrics.missingRateCurrencies,
                            baseCurrency = baseCurrency,
                            customCurrencies = customCurrencies,
                            privacyMode = prefs.privacyMode,
                            onTogglePrivacy = {
                                scope.launch {
                                    container.preferences.togglePrivacyMode()
                                    refreshWidgets()
                                }
                            },
                            onSaveAccount = { acc ->
                                if (acc.type == AccountType.CREDIT_CARD && acc.dueDayOfMonth != null) {
                                    onRequestNotificationPermission()
                                }
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.ledgerRepository.saveAccount(acc)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onArchiveAccount = { id, arch ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.ledgerRepository.setAccountArchived(id, arch)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onDeleteAccount = { id ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.ledgerRepository.deleteAccount(id)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onQuickTransferFrom = { accId ->
                                entryInitialTypeName = TransactionType.TRANSFER.name
                                entryInitialAccountId = accId
                                entryInitialCategoryId = null
                                editingTransactionId = null
                                showEntrySheet = true
                            },
                            onSavePerson = { p ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.ledgerRepository.savePerson(p)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onDeletePerson = { p ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.ledgerRepository.deletePerson(p)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onRecordPersonEntry = { personId, dir, amt, curr, note, moveMoney, accId ->
                                try {
                                    withContext(Dispatchers.IO) {
                                        container.ledgerRepository.recordPersonEntry(
                                            personId = personId,
                                            direction = dir,
                                            amountMinor = amt,
                                            currencyCode = curr,
                                            note = note,
                                            moveMoney = moveMoney,
                                            accountId = accId
                                        )
                                    }
                                    refreshWidgets()
                                    Result.success(Unit)
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                                    showMessage(context.getString(R.string.msg_debt_entry_failed, detail))
                                    Result.failure(e)
                                }
                            },
                            onDeletePersonEntry = { entryId ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.ledgerRepository.deletePersonEntry(entryId)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onHasTransactionsForAccount = { accId ->
                                withContext(Dispatchers.IO) {
                                    container.ledgerRepository.hasTransactionsForAccount(accId)
                                }
                            },
                            onLoadAccountDeleteImpact = { accId ->
                                withContext(Dispatchers.IO) {
                                    container.ledgerRepository.getAccountDeleteImpact(accId)
                                }
                            },
                            onLoadPersonDeleteImpact = { personId ->
                                withContext(Dispatchers.IO) {
                                    container.ledgerRepository.getPersonDeleteImpact(personId)
                                }
                            }
                        )

                        MainTab.CATEGORIES -> CategoriesScreen(
                            period = activePeriod,
                            categories = categories,
                            expenseBreakdown = metrics.expenseBreakdown,
                            incomeBreakdown = metrics.incomeBreakdown,
                            baseCurrency = baseCurrency,
                            privacyMode = prefs.privacyMode,
                            onPreviousPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, -1L, prefs.monthStartDay) },
                            onNextPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, 1L, prefs.monthStartDay) },
                            onSelectPeriodType = { type -> activePeriod = PeriodCalculator.currentPeriod(type, monthStartDay = prefs.monthStartDay) },
                            onQuickAddForCategory = { type, cat ->
                                entryInitialTypeName = type.name
                                entryInitialCategoryId = cat.id
                                entryInitialAccountId = prefs.defaultAccountId.takeIf { it > 0L }
                                editingTransactionId = null
                                showEntrySheet = true
                            },
                            onSaveCategory = { cat ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.financeRepository.saveCategory(cat)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onDeleteCategory = { cat ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.financeRepository.deleteCategory(cat)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onLoadDeleteImpact = { catId ->
                                withContext(Dispatchers.IO) {
                                    container.financeRepository.getCategoryDeleteImpact(catId)
                                }
                            }
                        )

                        MainTab.TRANSACTIONS -> TransactionsScreen(
                            period = activePeriod,
                            transactions = transactions,
                            accounts = accounts,
                            categories = categories,
                            tags = tags,
                            recurringRules = recurringRules,
                            customCurrencies = customCurrencies,
                            exchangeRates = exchangeRatesMap,
                            baseCurrency = baseCurrency,
                            privacyMode = prefs.privacyMode,
                            onPreviousPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, -1L, prefs.monthStartDay) },
                            onNextPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, 1L, prefs.monthStartDay) },
                            onSelectPeriodType = { type -> activePeriod = PeriodCalculator.currentPeriod(type, monthStartDay = prefs.monthStartDay) },
                            onEditTransaction = { details ->
                                editingTransactionId = details.transaction.id
                                entryInitialTypeName = details.transaction.type.name
                                entryInitialCategoryId = details.transaction.categoryId
                                entryInitialAccountId = details.transaction.accountId
                                showEntrySheet = true
                            },
                            onConfirmRecurring = { ruleId ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.financeRepository.confirmPendingRecurringRule(ruleId)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onSkipRecurring = { ruleId ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.financeRepository.skipPendingRecurringRule(ruleId)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            }
                        )

                        MainTab.BUDGET -> BudgetScreen(
                            budgetProgressList = metrics.budgetProgressList,
                            categories = categories,
                            baseCurrency = baseCurrency,
                            customCurrencies = customCurrencies,
                            privacyMode = prefs.privacyMode,
                            onSaveBudget = { b ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.financeRepository.saveBudget(b)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            },
                            onDeleteBudget = { b ->
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            container.financeRepository.deleteBudget(b)
                                        }
                                        refreshWidgets()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    }
                                }
                            }
                        )

                        MainTab.OVERVIEW -> OverviewScreen(
                            period = activePeriod,
                            periodIncomeMinor = metrics.periodIncome,
                            periodExpenseMinor = metrics.periodExpense,
                            expenseBreakdown = metrics.expenseBreakdown,
                            incomeBreakdown = metrics.incomeBreakdown,
                            sixMonthTrends = metrics.sixMonthTrends,
                            baseCurrency = baseCurrency,
                            privacyMode = prefs.privacyMode,
                            isExportingPdf = isExportingPdf,
                            onPreviousPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, -1L, prefs.monthStartDay) },
                            onNextPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, 1L, prefs.monthStartDay) },
                            onSelectPeriodType = { type -> activePeriod = PeriodCalculator.currentPeriod(type, monthStartDay = prefs.monthStartDay) },
                            onExportPdfReport = {
                                if (isExportingPdf) return@OverviewScreen
                                isExportingPdf = true
                                val labels = PdfLabels(
                                    title = context.getString(R.string.pdf_title),
                                    periodLabel = context.getString(R.string.pdf_period),
                                    generatedLabel = context.getString(R.string.pdf_generated),
                                    summaryHeading = context.getString(R.string.pdf_summary),
                                    netWorthLabel = context.getString(R.string.net_worth),
                                    incomeLabel = context.getString(R.string.income),
                                    expenseLabel = context.getString(R.string.expense),
                                    netCashFlowLabel = context.getString(R.string.net_cashflow),
                                    accountsHeading = context.getString(R.string.tab_accounts),
                                    spendingByCategoryHeading = context.getString(R.string.spending_by_category),
                                    transactionsHeading = context.getString(R.string.tab_transactions),
                                    splitLabel = context.getString(R.string.pdf_split_label),
                                    truncatedTemplate = context.getString(R.string.pdf_truncated_fmt)
                                )
                                scope.launch {
                                    try {
                                        val pdfFile = withContext(Dispatchers.IO) {
                                            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                                            ReceiptStorage.pruneOldExports(dir)
                                            val file = File(dir, "openmoney_report_${System.currentTimeMillis()}.pdf")
                                            FileOutputStream(file).use { out ->
                                                PdfReportGenerator.generateReport(
                                                    output = out,
                                                    period = activePeriod,
                                                    baseCurrency = baseCurrency,
                                                    customCurrencies = customCurrencies,
                                                    netWorthBaseMinor = metrics.netWorthBaseMinor,
                                                    totalIncomeMinor = metrics.periodIncome,
                                                    totalExpenseMinor = metrics.periodExpense,
                                                    accounts = accounts,
                                                    expenseBreakdown = metrics.expenseBreakdown,
                                                    transactions = transactions,
                                                    labels = labels,
                                                    locale = locale
                                                )
                                            }
                                            file
                                        }
                                        val shareUri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            pdfFile
                                        )
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/pdf"
                                            putExtra(Intent.EXTRA_STREAM, shareUri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        onSuppressNextBackgroundLock()
                                        try {
                                            context.startActivity(
                                                Intent.createChooser(
                                                    shareIntent,
                                                    context.getString(R.string.share_pdf_title)
                                                )
                                            )
                                        } catch (_: ActivityNotFoundException) {
                                            showMessage(context.getString(R.string.msg_no_share_app))
                                        }
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        showError(e)
                                    } finally {
                                        isExportingPdf = false
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showEntrySheet) {
        key(editingTransactionId) {
            TransactionEntrySheet(
                initialType = entryInitialType,
                initialCategoryId = entryInitialCategoryId,
                initialAccountId = entryInitialAccountId,
                editingTransaction = editingTransaction,
                editingTransactionId = editingTransactionId,
                accounts = accounts,
                categories = categories,
                tags = tags,
                customCurrencies = customCurrencies,
                exchangeRates = exchangeRatesMap,
                baseCurrency = prefs.baseCurrency,
                receiptStorage = container.receiptStorage,
                onCreateTag = { name -> container.financeRepository.createOrGetTag(name) },
                onSave = { tx, splits, tagIds ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                container.ledgerRepository.saveTransaction(tx, splits, tagIds)
                            }
                            container.preferences.setDefaultAccountId(tx.accountId)
                            refreshWidgets()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onDelete = { id ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                container.ledgerRepository.deleteTransaction(id)
                            }
                            refreshWidgets()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            showError(e)
                        }
                    }
                },
                onSuppressNextBackgroundLock = onSuppressNextBackgroundLock,
                onShowMessage = ::showMessage,
                onDismiss = {
                    showEntrySheet = false
                    editingTransactionId = null
                }
            )
        }
    }
}
