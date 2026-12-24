package io.openmoney.app.ui

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.glance.appwidget.updateAll
import io.openmoney.app.AppContainer
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.core.prefs.UserPreferences
import io.openmoney.app.core.security.PinHasher
import io.openmoney.app.data.backup.PdfReportGenerator
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.SeedData
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.TransactionWithDetails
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

private enum class MainTab(val titleRes: Int) {
    ACCOUNTS(R.string.tab_accounts),
    CATEGORIES(R.string.tab_categories),
    TRANSACTIONS(R.string.tab_transactions),
    BUDGET(R.string.tab_budget),
    OVERVIEW(R.string.tab_overview)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenMoneyRoot(
    container: AppContainer,
    prefs: UserPreferences,
    pendingQuickAction: TransactionType?,
    onConsumeQuickAction: () -> Unit,
    onApplyLanguage: (String) -> Unit,
    onRequestBiometricUnlock: (onSuccess: () -> Unit) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // App lock state
    var unlocked by rememberSaveable { mutableStateOf(false) }

    // Process due recurring rules on launch
    LaunchedEffect(prefs.onboardingCompleted) {
        if (prefs.onboardingCompleted) {
            withContext(Dispatchers.IO) {
                container.financeRepository.processDueRecurringRules()
            }
        }
    }

    // Gate 1: PIN / Biometric Lock Screen
    if (prefs.isPinLockEnabled && !unlocked) {
        LockScreen(
            biometricEnabled = prefs.biometricEnabled,
            onVerifyPin = { pin -> PinHasher.verifyPin(pin, prefs.pinHash, prefs.pinSalt) },
            onRequestBiometric = { onRequestBiometricUnlock { unlocked = true } },
            onUnlocked = { unlocked = true }
        )
        return
    }

    // Gate 2: First-Launch 2-Step Onboarding
    if (!prefs.onboardingCompleted) {
        OnboardingScreen(
            onCompleteWithStarterData = { baseCurr ->
                scope.launch {
                    val isArabic = Locale.getDefault().language == "ar"
                    val defAcc = withContext(Dispatchers.IO) {
                        SeedData.populateDefaults(container.database, baseCurr, isArabic)
                    }
                    container.preferences.setBaseCurrency(baseCurr)
                    if (defAcc > 0L) container.preferences.setDefaultAccountId(defAcc)
                    container.preferences.setOnboardingCompleted(true)
                }
            },
            onCompleteBlank = { baseCurr ->
                scope.launch {
                    container.preferences.setBaseCurrency(baseCurr)
                    container.preferences.setOnboardingCompleted(true)
                }
            },
            onImport1MoneyCsv = { baseCurr, uri ->
                scope.launch {
                    val text = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    }
                    withContext(Dispatchers.IO) {
                        container.csvManager.import1MoneyCsv(text, baseCurr)
                    }
                    container.preferences.setBaseCurrency(baseCurr)
                    container.preferences.setOnboardingCompleted(true)
                }
            }
        )
        return
    }

    // Observe all live Room streams
    val accounts by container.financeRepository.observeAllAccounts().collectAsState(initial = emptyList())
    val categories by container.financeRepository.observeAllCategories().collectAsState(initial = emptyList())
    val tags by container.financeRepository.observeAllTags().collectAsState(initial = emptyList())
    val transactions by container.financeRepository.observeAllTransactionsWithDetails().collectAsState(initial = emptyList())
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

    var activePeriod by remember(prefs.monthStartDay) {
        mutableStateOf(PeriodCalculator.currentPeriod(PeriodType.MONTH, monthStartDay = prefs.monthStartDay))
    }

    // Transaction Entry Sheet state
    var showEntrySheet by remember { mutableStateOf(false) }
    var entryInitialType by remember { mutableStateOf(TransactionType.EXPENSE) }
    var entryInitialCategoryId by remember { mutableStateOf<Long?>(null) }
    var entryInitialAccountId by remember { mutableStateOf<Long?>(null) }
    var editingTransaction by remember { mutableStateOf<TransactionWithDetails?>(null) }

    // Handle widget / launcher shortcut deep links
    LaunchedEffect(pendingQuickAction) {
        if (pendingQuickAction != null) {
            entryInitialType = pendingQuickAction
            entryInitialCategoryId = null
            entryInitialAccountId = prefs.defaultAccountId.takeIf { it > 0L }
            editingTransaction = null
            showEntrySheet = true
            onConsumeQuickAction()
        }
    }

    fun refreshWidgets() {
        scope.launch {
            runCatching { BalanceSummaryWidget().updateAll(context) }
        }
    }

    fun showMessage(msg: String) {
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    // Derived financial views
    val netWorthBaseMinor = remember(accounts, prefs.baseCurrency, exchangeRatesMap, customCurrencies) {
        container.financeRepository.computeTotalNetWorthBaseMinor(accounts, prefs.baseCurrency, exchangeRatesMap, customCurrencies)
    }
    val perCurrencyTotals = remember(accounts) {
        container.financeRepository.computePerCurrencyTotals(accounts)
    }
    val expenseBreakdown = remember(transactions, categories, activePeriod, prefs.baseCurrency, exchangeRatesMap, customCurrencies) {
        container.financeRepository.computeCategoryBreakdown(
            transactions, categories, CategoryKind.EXPENSE, activePeriod, prefs.baseCurrency, exchangeRatesMap, customCurrencies
        )
    }
    val incomeBreakdown = remember(transactions, categories, activePeriod, prefs.baseCurrency, exchangeRatesMap, customCurrencies) {
        container.financeRepository.computeCategoryBreakdown(
            transactions, categories, CategoryKind.INCOME, activePeriod, prefs.baseCurrency, exchangeRatesMap, customCurrencies
        )
    }
    val (periodIncome, periodExpense) = remember(transactions, activePeriod, prefs.baseCurrency, exchangeRatesMap, customCurrencies) {
        container.financeRepository.computeCashFlowTotals(
            transactions, activePeriod, prefs.baseCurrency, exchangeRatesMap, customCurrencies
        )
    }
    val budgetProgressList = remember(budgets, transactions, categories, exchangeRatesMap, customCurrencies, prefs.baseCurrency, prefs.monthStartDay) {
        container.financeRepository.computeBudgetProgressList(
            budgets, transactions, categories, exchangeRatesMap, customCurrencies, prefs.baseCurrency, prefs.monthStartDay
        )
    }
    val sixMonthTrends = remember(transactions, prefs.baseCurrency, exchangeRatesMap, customCurrencies, prefs.monthStartDay) {
        container.financeRepository.computeSixMonthTrends(
            transactions, prefs.baseCurrency, exchangeRatesMap, customCurrencies, prefs.monthStartDay
        )
    }

    if (showSettings) {
        SettingsScreen(
            prefs = prefs,
            accounts = accounts,
            categories = categories,
            exchangeRates = exchangeRatesList,
            customCurrencies = customCurrencies,
            recurringRules = recurringRules,
            onBack = { showSettings = false },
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
            onSetMonthStartDay = { day -> scope.launch { container.preferences.setMonthStartDay(day) } },
            onSaveExchangeRate = { from, to, rate ->
                scope.launch(Dispatchers.IO) {
                    container.financeRepository.saveExchangeRate(from, to, rate)
                }
            },
            onDeleteExchangeRate = { rate ->
                scope.launch(Dispatchers.IO) { container.financeRepository.deleteExchangeRate(rate) }
            },
            onSaveCustomCurrency = { code, name, sym, dec ->
                scope.launch(Dispatchers.IO) { container.financeRepository.saveCustomCurrency(code, name, sym, dec) }
            },
            onDeleteCustomCurrency = { code ->
                scope.launch(Dispatchers.IO) { container.financeRepository.deleteCustomCurrency(code) }
            },
            onSaveRecurringRule = { rule ->
                scope.launch(Dispatchers.IO) { container.financeRepository.saveRecurringRule(rule) }
            },
            onDeleteRecurringRule = { rule ->
                scope.launch(Dispatchers.IO) { container.financeRepository.deleteRecurringRule(rule) }
            },
            onSetPin = { pin ->
                scope.launch {
                    val rec = PinHasher.hashPin(pin)
                    container.preferences.setPin(rec.hashBase64, rec.saltBase64)
                    unlocked = true
                    showMessage("PIN lock updated")
                }
            },
            onRemovePin = {
                scope.launch {
                    container.preferences.clearPin()
                    showMessage("PIN lock removed")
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
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            val data = container.backupManager.exportJsonString()
                            context.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray(Charsets.UTF_8)) }
                            true
                        }.getOrDefault(false)
                    }
                    showMessage(if (ok) "JSON backup saved" else "Backup export failed")
                }
            },
            onImportJson = { uri ->
                scope.launch {
                    val summary = withContext(Dispatchers.IO) {
                        runCatching {
                            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@runCatching null
                            container.backupManager.restoreFromJsonString(text)
                        }.getOrNull()
                    }
                    refreshWidgets()
                    showMessage(
                        if (summary != null) "Restored ${summary.transactionsRestored} transactions & ${summary.accountsRestored} accounts"
                        else "Invalid JSON backup file"
                    )
                }
            },
            onExportEncrypted = { uri, pw ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            val bytes = container.backupManager.exportEncryptedBytes(pw)
                            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            true
                        }.getOrDefault(false)
                    }
                    showMessage(if (ok) "AES-256 encrypted backup saved" else "Encrypted backup failed")
                }
            },
            onImportEncrypted = { uri, pw ->
                scope.launch {
                    val summary = withContext(Dispatchers.IO) {
                        runCatching {
                            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
                            container.backupManager.restoreFromEncryptedBytes(bytes, pw)
                        }.getOrNull()
                    }
                    refreshWidgets()
                    showMessage(
                        if (summary != null) "Decrypted & restored ${summary.transactionsRestored} transactions"
                        else "Decryption failed — wrong password or corrupted file"
                    )
                }
            },
            onExportSqlite = { uri ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            container.backupManager.exportRawSqlite(out)
                        } ?: false
                    }
                    showMessage(if (ok) "SQLite database exported" else "SQLite export failed")
                }
            },
            onExportCsv = { uri ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            val csv = container.csvManager.exportOpenMoneyCsv(customCurrencies)
                            context.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                            true
                        }.getOrDefault(false)
                    }
                    showMessage(if (ok) "CSV exported" else "CSV export failed")
                }
            },
            onImportCsv = { uri ->
                scope.launch {
                    val summary = withContext(Dispatchers.IO) {
                        runCatching {
                            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@runCatching null
                            container.csvManager.importCsvAutoDetect(text, prefs.baseCurrency, customCurrencies)
                        }.getOrNull()
                    }
                    refreshWidgets()
                    showMessage(
                        if (summary != null) "Imported ${summary.rowsImported} rows (${summary.accountsCreated} new accounts)"
                        else "CSV import failed"
                    )
                }
            },
            onImport1MoneyCsv = { uri ->
                scope.launch {
                    val summary = withContext(Dispatchers.IO) {
                        runCatching {
                            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@runCatching null
                            container.csvManager.import1MoneyCsv(text, prefs.baseCurrency, customCurrencies)
                        }.getOrNull()
                    }
                    refreshWidgets()
                    showMessage(
                        if (summary != null) "1Money import: ${summary.rowsImported} transactions, ${summary.categoriesCreated} categories"
                        else "1Money CSV import failed"
                    )
                }
            },
            onConfigureAutoBackup = { uri, enabled, retention ->
                scope.launch {
                    container.preferences.setAutoBackupConfig(uri, enabled, retention)
                    showMessage("Auto-backup configured (keep last $retention)")
                }
            },
            onRecalculateBalances = {
                scope.launch {
                    val report = withContext(Dispatchers.IO) { container.ledgerRepository.recalculateBalances() }
                    refreshWidgets()
                    showMessage(
                        if (report.accountsFixed == 0) "Verified ${report.accountsChecked} accounts — all balances exact!"
                        else "Repaired ${report.accountsFixed} of ${report.accountsChecked} accounts from ledger"
                    )
                }
            }
        )
        return
    }

    val currentTab = MainTab.entries[selectedTabIndex]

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
                entryInitialType = TransactionType.EXPENSE
                entryInitialCategoryId = null
                entryInitialAccountId = prefs.defaultAccountId.takeIf { it > 0L }
                editingTransaction = null
                showEntrySheet = true
            }) {
                Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.add))
            }
        },
        bottomBar = {
            NavigationBar {
                val navIcons = listOf(
                    Icons.Rounded.AccountBalanceWallet,
                    Icons.Rounded.GridView,
                    Icons.AutoMirrored.Rounded.ReceiptLong,
                    Icons.Rounded.Savings,
                    Icons.Rounded.PieChart
                )
                MainTab.entries.forEachIndexed { idx, tab ->
                    NavigationBarItem(
                        selected = selectedTabIndex == idx,
                        onClick = { selectedTabIndex = idx },
                        icon = { Icon(navIcons[idx], contentDescription = stringResource(tab.titleRes)) },
                        label = { Text(stringResource(tab.titleRes), maxLines = 1) }
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (currentTab) {
                MainTab.ACCOUNTS -> AccountsScreen(
                    accounts = accounts,
                    persons = persons,
                    totalNetWorthBaseMinor = netWorthBaseMinor,
                    perCurrencyTotals = perCurrencyTotals,
                    baseCurrency = baseCurrency,
                    customCurrencies = customCurrencies,
                    privacyMode = prefs.privacyMode,
                    onTogglePrivacy = { scope.launch { container.preferences.togglePrivacyMode(); refreshWidgets() } },
                    onSaveAccount = { acc ->
                        scope.launch(Dispatchers.IO) {
                            container.ledgerRepository.saveAccount(acc)
                            refreshWidgets()
                        }
                    },
                    onArchiveAccount = { id, arch ->
                        scope.launch(Dispatchers.IO) {
                            container.ledgerRepository.setAccountArchived(id, arch)
                            refreshWidgets()
                        }
                    },
                    onDeleteAccount = { id ->
                        scope.launch(Dispatchers.IO) {
                            container.ledgerRepository.deleteAccount(id)
                            refreshWidgets()
                        }
                    },
                    onQuickTransferFrom = { accId ->
                        entryInitialType = TransactionType.TRANSFER
                        entryInitialAccountId = accId
                        entryInitialCategoryId = null
                        editingTransaction = null
                        showEntrySheet = true
                    },
                    onSavePerson = { p -> scope.launch(Dispatchers.IO) { container.ledgerRepository.savePerson(p) } },
                    onDeletePerson = { p -> scope.launch(Dispatchers.IO) { container.ledgerRepository.deletePerson(p); refreshWidgets() } },
                    onRecordPersonEntry = { personId, dir, amt, curr, note, moveMoney, accId ->
                        scope.launch(Dispatchers.IO) {
                            container.ledgerRepository.recordPersonEntry(
                                personId = personId,
                                direction = dir,
                                amountMinor = amt,
                                currencyCode = curr,
                                note = note,
                                moveMoney = moveMoney,
                                accountId = accId
                            )
                            refreshWidgets()
                        }
                    },
                    onDeletePersonEntry = { entryId ->
                        scope.launch(Dispatchers.IO) {
                            container.ledgerRepository.deletePersonEntry(entryId)
                            refreshWidgets()
                        }
                    }
                )

                MainTab.CATEGORIES -> CategoriesScreen(
                    period = activePeriod,
                    categories = categories,
                    expenseBreakdown = expenseBreakdown,
                    incomeBreakdown = incomeBreakdown,
                    baseCurrency = baseCurrency,
                    privacyMode = prefs.privacyMode,
                    onPreviousPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, -1L, prefs.monthStartDay) },
                    onNextPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, 1L, prefs.monthStartDay) },
                    onSelectPeriodType = { type -> activePeriod = PeriodCalculator.currentPeriod(type, monthStartDay = prefs.monthStartDay) },
                    onQuickAddForCategory = { type, cat ->
                        entryInitialType = type
                        entryInitialCategoryId = cat.id
                        entryInitialAccountId = prefs.defaultAccountId.takeIf { it > 0L }
                        editingTransaction = null
                        showEntrySheet = true
                    },
                    onSaveCategory = { cat -> scope.launch(Dispatchers.IO) { container.financeRepository.saveCategory(cat) } },
                    onDeleteCategory = { cat -> scope.launch(Dispatchers.IO) { container.financeRepository.deleteCategory(cat) } }
                )

                MainTab.TRANSACTIONS -> TransactionsScreen(
                    period = activePeriod,
                    transactions = transactions,
                    accounts = accounts,
                    categories = categories,
                    tags = tags,
                    recurringRules = recurringRules,
                    customCurrencies = customCurrencies,
                    baseCurrency = baseCurrency,
                    privacyMode = prefs.privacyMode,
                    onPreviousPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, -1L, prefs.monthStartDay) },
                    onNextPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, 1L, prefs.monthStartDay) },
                    onSelectPeriodType = { type -> activePeriod = PeriodCalculator.currentPeriod(type, monthStartDay = prefs.monthStartDay) },
                    onEditTransaction = { details ->
                        editingTransaction = details
                        entryInitialType = details.transaction.type
                        entryInitialCategoryId = details.transaction.categoryId
                        entryInitialAccountId = details.transaction.accountId
                        showEntrySheet = true
                    },
                    onConfirmRecurring = { ruleId ->
                        scope.launch(Dispatchers.IO) {
                            container.financeRepository.confirmPendingRecurringRule(ruleId)
                            refreshWidgets()
                        }
                    },
                    onSkipRecurring = { ruleId ->
                        scope.launch(Dispatchers.IO) { container.financeRepository.skipPendingRecurringRule(ruleId) }
                    }
                )

                MainTab.BUDGET -> BudgetScreen(
                    budgetProgressList = budgetProgressList,
                    categories = categories,
                    baseCurrency = baseCurrency,
                    customCurrencies = customCurrencies,
                    privacyMode = prefs.privacyMode,
                    onSaveBudget = { b -> scope.launch(Dispatchers.IO) { container.financeRepository.saveBudget(b) } },
                    onDeleteBudget = { b -> scope.launch(Dispatchers.IO) { container.financeRepository.deleteBudget(b) } }
                )

                MainTab.OVERVIEW -> OverviewScreen(
                    period = activePeriod,
                    periodIncomeMinor = periodIncome,
                    periodExpenseMinor = periodExpense,
                    expenseBreakdown = expenseBreakdown,
                    incomeBreakdown = incomeBreakdown,
                    sixMonthTrends = sixMonthTrends,
                    baseCurrency = baseCurrency,
                    privacyMode = prefs.privacyMode,
                    onPreviousPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, -1L, prefs.monthStartDay) },
                    onNextPeriod = { activePeriod = PeriodCalculator.shift(activePeriod, 1L, prefs.monthStartDay) },
                    onSelectPeriodType = { type -> activePeriod = PeriodCalculator.currentPeriod(type, monthStartDay = prefs.monthStartDay) },
                    onExportPdfReport = {
                        scope.launch {
                            val pdfFile = withContext(Dispatchers.IO) {
                                val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                                val file = File(dir, "openmoney_report_${System.currentTimeMillis()}.pdf")
                                FileOutputStream(file).use { out ->
                                    PdfReportGenerator.generateReport(
                                        output = out,
                                        period = activePeriod,
                                        baseCurrency = baseCurrency,
                                        customCurrencies = customCurrencies,
                                        netWorthBaseMinor = netWorthBaseMinor,
                                        totalIncomeMinor = periodIncome,
                                        totalExpenseMinor = periodExpense,
                                        accounts = accounts,
                                        expenseBreakdown = expenseBreakdown,
                                        transactions = transactions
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
                            context.startActivity(Intent.createChooser(shareIntent, "Share PDF Report"))
                        }
                    }
                )
            }
        }
    }

    if (showEntrySheet) {
        TransactionEntrySheet(
            initialType = entryInitialType,
            initialCategoryId = entryInitialCategoryId,
            initialAccountId = entryInitialAccountId,
            editingTransaction = editingTransaction,
            accounts = accounts,
            categories = categories,
            tags = tags,
            customCurrencies = customCurrencies,
            exchangeRates = exchangeRatesMap,
            baseCurrency = prefs.baseCurrency,
            receiptStorage = container.receiptStorage,
            onCreateTag = { name -> container.financeRepository.createOrGetTag(name) },
            onSave = { tx, splits, tagIds ->
                scope.launch(Dispatchers.IO) {
                    container.ledgerRepository.saveTransaction(tx, splits, tagIds)
                    container.preferences.setDefaultAccountId(tx.accountId)
                    refreshWidgets()
                }
            },
            onDelete = { id ->
                scope.launch(Dispatchers.IO) {
                    container.ledgerRepository.deleteTransaction(id)
                    refreshWidgets()
                }
            },
            onDismiss = { showEntrySheet = false }
        )
    }
}
