package io.openmoney.app.ui.screens.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.openmoney.app.BuildConfig
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.prefs.ThemeMode
import io.openmoney.app.core.prefs.UserPreferences
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.ExchangeRateEntity
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.ui.components.CurrencyPickerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    prefs: UserPreferences,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    exchangeRates: List<ExchangeRateEntity>,
    customCurrencies: List<CurrencyInfo>,
    recurringRules: List<RecurringRuleEntity>,
    onBack: () -> Unit,
    onSuppressNextBackgroundLock: () -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    onVerifyCurrentPin: suspend (String) -> Boolean = { true },
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetLanguage: (String) -> Unit,
    onSetBaseCurrency: (String) -> Unit,
    onSetMonthStartDay: (Int) -> Unit,
    onSaveExchangeRate: (String, String, BigDecimal) -> Unit,
    onDeleteExchangeRate: (ExchangeRateEntity) -> Unit,
    onSaveCustomCurrency: (String, String, String, Int) -> Unit,
    onDeleteCustomCurrency: (String) -> Unit,
    onSaveRecurringRule: (RecurringRuleEntity) -> Unit,
    onDeleteRecurringRule: (RecurringRuleEntity) -> Unit,
    onSetPin: (String) -> Unit,
    onRemovePin: () -> Unit,
    onSetBiometric: (Boolean) -> Unit,
    onSetPrivacyMode: (Boolean) -> Unit,
    onSetScreenSecurity: (Boolean) -> Unit,
    onExportJson: (Uri) -> Unit,
    onImportJson: (Uri) -> Unit,
    onExportEncrypted: (Uri, String) -> Unit,
    onImportEncrypted: (Uri, String) -> Unit,
    onExportSqlite: (Uri) -> Unit,
    onExportCsv: (Uri) -> Unit,
    onImportCsv: (Uri) -> Unit,
    onImport1MoneyCsv: (Uri) -> Unit,
    onConfigureAutoBackup: (String, Boolean, Int) -> Unit,
    onRecalculateBalances: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCurrencyPicker by rememberSaveable { mutableStateOf(false) }
    var showExchangeRateDialog by rememberSaveable { mutableStateOf(false) }
    var showCustomCurrencyDialog by rememberSaveable { mutableStateOf(false) }
    var showAddRecurringDialog by rememberSaveable { mutableStateOf(false) }
    var showPinDialog by rememberSaveable { mutableStateOf(false) }
    var showRemovePinConfirm by rememberSaveable { mutableStateOf(false) }

    // URI-first encrypted export/import: never store plaintext password in rememberSaveable Bundle
    var pendingEncryptUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDecryptUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingJsonRestoreUriString by rememberSaveable { mutableStateOf<String?>(null) }

    var pendingDeleteRate by remember { mutableStateOf<ExchangeRateEntity?>(null) }
    var pendingDeleteCurrencyCode by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDeleteRuleId by rememberSaveable { mutableStateOf<Long?>(null) }
    val pendingDeleteRule = remember(pendingDeleteRuleId, recurringRules) {
        pendingDeleteRuleId?.let { id -> recurringRules.firstOrNull { it.id == id } }
    }
    var isRecalculating by remember { mutableStateOf(false) }

    val permFailedMsg = stringResource(R.string.msg_auto_backup_perm_failed)

    // SAF Launchers (all suppress false background PIN re-lock while picker is open)
    val exportJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(onExportJson)
    }
    val importJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingJsonRestoreUriString = uri.toString()
    }
    val exportEncLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) pendingEncryptUriString = uri.toString()
    }
    val importEncLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingDecryptUriString = uri.toString()
    }
    val exportSqliteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri?.let(onExportSqlite)
    }
    val exportCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let(onExportCsv)
    }
    val importCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onImportCsv)
    }
    val import1MoneyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onImport1MoneyCsv)
    }
    val autoBackupFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                true
            }.getOrDefault(false)
            if (granted) {
                onConfigureAutoBackup(treeUri.toString(), true, prefs.autoBackupRetention)
            } else {
                onShowMessage(permFailedMsg)
            }
        }
    }

    val decreaseDesc = stringResource(R.string.decrease)
    val increaseDesc = stringResource(R.string.increase)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            item(key = "sec_appearance") {
                SettingsSectionCard(stringResource(R.string.section_appearance)) {
                    Text(stringResource(R.string.theme_mode), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            ThemeMode.SYSTEM to R.string.theme_system,
                            ThemeMode.LIGHT to R.string.theme_light,
                            ThemeMode.DARK to R.string.theme_dark,
                            ThemeMode.AMOLED to R.string.theme_amoled
                        ).forEach { (mode, res) ->
                            FilterChip(
                                selected = prefs.themeMode == mode,
                                onClick = { onSetThemeMode(mode) },
                                label = { Text(stringResource(res)) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.dynamic_color), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = prefs.dynamicColor, onCheckedChange = onSetDynamicColor)
                    }
                    HorizontalDivider()
                    Text(stringResource(R.string.language), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "system" to R.string.lang_system,
                            "en" to R.string.lang_en,
                            "ar" to R.string.lang_ar
                        ).forEach { (tag, res) ->
                            FilterChip(
                                selected = prefs.languageTag == tag,
                                onClick = { onSetLanguage(tag) },
                                label = { Text(stringResource(res)) }
                            )
                        }
                    }
                }
            }

            item(key = "sec_finance") {
                SettingsSectionCard(stringResource(R.string.section_finance)) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.base_currency)) },
                        supportingContent = { Text(prefs.baseCurrency) },
                        modifier = Modifier.clickable { showCurrencyPicker = true }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${stringResource(R.string.month_start_day)}: ${prefs.monthStartDay}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(
                                onClick = { onSetMonthStartDay((prefs.monthStartDay - 1).coerceAtLeast(1)) },
                                modifier = Modifier.semantics { contentDescription = decreaseDesc }
                            ) { Text("-") }
                            OutlinedButton(
                                onClick = { onSetMonthStartDay((prefs.monthStartDay + 1).coerceAtMost(28)) },
                                modifier = Modifier.semantics { contentDescription = increaseDesc }
                            ) { Text("+") }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.exchange_rates),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showExchangeRateDialog = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.add))
                        }
                    }
                    exchangeRates.forEach { rate ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "1 ${rate.fromCurrency} = ${rate.rateDecimal} ${rate.toCurrency}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { pendingDeleteRate = rate }) {
                                Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.custom_currencies),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showCustomCurrencyDialog = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.add))
                        }
                    }
                    customCurrencies.forEach { cc ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${cc.code} (${cc.symbol}) — ${cc.name}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(onClick = { pendingDeleteCurrencyCode = cc.code }) {
                                Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            item(key = "sec_recurring") {
                SettingsSectionCard(stringResource(R.string.recurring_transactions)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            pluralStringResource(R.plurals.rules_count, recurringRules.size, recurringRules.size),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showAddRecurringDialog = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.add_recurring))
                        }
                    }
                    recurringRules.forEach { rule ->
                        val curr = CurrencyCatalog.find(rule.currencyCode, customCurrencies)
                        val freqLabel = frequencyLabel(rule.frequency)
                        val modeLabel = stringResource(if (rule.autoPost) R.string.mode_auto else R.string.mode_remind)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rule.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${MoneyMath.formatBidi(rule.amountMinor, curr)} • $freqLabel • $modeLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { pendingDeleteRuleId = rule.id }) {
                                Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            item(key = "sec_security") {
                SettingsSectionCard(stringResource(R.string.section_security)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.app_lock_pin), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(onClick = { showPinDialog = true }) {
                                Text(stringResource(R.string.set_pin), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (prefs.isPinLockEnabled) {
                                TextButton(onClick = { showRemovePinConfirm = true }) {
                                    Text(stringResource(R.string.remove_pin), maxLines = 1)
                                }
                            }
                        }
                    }
                    if (prefs.isPinLockEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(R.string.biometric_unlock), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Switch(checked = prefs.biometricEnabled, onCheckedChange = onSetBiometric)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.privacy_mode), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = prefs.privacyMode, onCheckedChange = onSetPrivacyMode)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.screen_security), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = prefs.screenSecurityEnabled, onCheckedChange = onSetScreenSecurity)
                    }
                }
            }

            item(key = "sec_data") {
                SettingsSectionCard(stringResource(R.string.section_data)) {
                    ActionRow(stringResource(R.string.export_json_backup)) {
                        onSuppressNextBackgroundLock()
                        exportJsonLauncher.launch("openmoney_backup.json")
                    }
                    ActionRow(stringResource(R.string.import_json_backup)) {
                        onSuppressNextBackgroundLock()
                        importJsonLauncher.launch(arrayOf("application/json", "text/*"))
                    }
                    ActionRow(stringResource(R.string.export_encrypted_backup)) {
                        onSuppressNextBackgroundLock()
                        exportEncLauncher.launch("openmoney_encrypted.omenc")
                    }
                    ActionRow(stringResource(R.string.import_encrypted_backup)) {
                        onSuppressNextBackgroundLock()
                        importEncLauncher.launch(arrayOf("*/*"))
                    }
                    ActionRow(stringResource(R.string.export_sqlite_backup)) {
                        onSuppressNextBackgroundLock()
                        exportSqliteLauncher.launch("openmoney.db")
                    }
                    HorizontalDivider()
                    ActionRow(stringResource(R.string.export_csv)) {
                        onSuppressNextBackgroundLock()
                        exportCsvLauncher.launch("openmoney_transactions.csv")
                    }
                    ActionRow(stringResource(R.string.import_csv)) {
                        onSuppressNextBackgroundLock()
                        importCsvLauncher.launch(arrayOf("text/*", "text/csv", "application/octet-stream"))
                    }
                    ActionRow(stringResource(R.string.import_1money_csv)) {
                        onSuppressNextBackgroundLock()
                        import1MoneyLauncher.launch(arrayOf("text/*", "text/csv", "application/octet-stream"))
                    }
                    HorizontalDivider()
                    val autoStatus = if (prefs.autoBackupEnabled) {
                        stringResource(R.string.auto_backup_active_fmt, prefs.autoBackupRetention)
                    } else {
                        stringResource(R.string.auto_backup_not_set)
                    }
                    ActionRow(label = "${stringResource(R.string.auto_backup_folder)}: $autoStatus") {
                        onSuppressNextBackgroundLock()
                        autoBackupFolderLauncher.launch(null)
                    }
                    if (prefs.autoBackupEnabled) {
                        Text(stringResource(R.string.auto_backup_retention), style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(3, 7, 14, 30).forEach { count ->
                                FilterChip(
                                    selected = prefs.autoBackupRetention == count,
                                    onClick = { onConfigureAutoBackup(prefs.autoBackupTreeUri, true, count) },
                                    label = { Text(stringResource(R.string.auto_backup_keep_fmt, count)) }
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.recalculate_balances), fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(stringResource(R.string.recalculate_balances_desc)) },
                        leadingContent = { Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        modifier = Modifier.clickable(enabled = !isRecalculating) {
                            if (!isRecalculating) {
                                isRecalculating = true
                                onRecalculateBalances()
                                isRecalculating = false
                            }
                        }
                    )
                }
            }

            item(key = "sec_about") {
                SettingsSectionCard(stringResource(R.string.section_about)) {
                    Text("OpenMoney v${BuildConfig.VERSION_NAME}", fontWeight = FontWeight.Bold)
                    Text(
                        stringResource(R.string.about_foss),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showCurrencyPicker) {
        CurrencyPickerDialog(
            currencies = CurrencyCatalog.all(customCurrencies),
            selectedCode = prefs.baseCurrency,
            onSelect = { onSetBaseCurrency(it.code) },
            onDismiss = { showCurrencyPicker = false }
        )
    }

    if (showExchangeRateDialog) {
        AddExchangeRateDialog(
            defaultTo = prefs.baseCurrency,
            onSave = { from, to, rate ->
                onSaveExchangeRate(from, to, rate)
                showExchangeRateDialog = false
            },
            onDismiss = { showExchangeRateDialog = false }
        )
    }

    if (showCustomCurrencyDialog) {
        AddCustomCurrencyDialog(
            onSave = { code, name, sym, dec ->
                onSaveCustomCurrency(code, name, sym, dec)
                showCustomCurrencyDialog = false
            },
            onDismiss = { showCustomCurrencyDialog = false }
        )
    }

    if (showAddRecurringDialog) {
        AddRecurringRuleDialog(
            accounts = accounts.filter { !it.isArchived },
            categories = categories.filter { !it.isArchived && it.parentId == null },
            customCurrencies = customCurrencies,
            onSave = {
                onSaveRecurringRule(it)
                showAddRecurringDialog = false
            },
            onDismiss = { showAddRecurringDialog = false }
        )
    }

    if (showPinDialog) {
        var currentPinInput by remember { mutableStateOf("") }
        var pinInput by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf<String?>(null) }
        var isWorking by remember { mutableStateOf(false) }
        val errInvalidPin = stringResource(R.string.error_invalid_pin)
        val errWrongCurrent = stringResource(R.string.error_wrong_current_pin)
        AlertDialog(
            onDismissRequest = { if (!isWorking) showPinDialog = false },
            title = { Text(stringResource(R.string.set_pin)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (prefs.isPinLockEnabled) {
                        OutlinedTextField(
                            value = currentPinInput,
                            onValueChange = {
                                if (it.length <= 6 && it.all { ch -> ch in '0'..'9' }) {
                                    currentPinInput = it
                                    pinError = null
                                }
                            },
                            label = { Text(stringResource(R.string.current_pin)) },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = {
                            if (it.length <= 6 && it.all { ch -> ch in '0'..'9' }) {
                                pinInput = it
                                pinError = null
                            } else if (it.length <= 6) {
                                pinError = errInvalidPin
                            }
                        },
                        label = { Text(stringResource(R.string.new_pin)) },
                        isError = pinError != null,
                        supportingText = pinError?.let { msg -> { Text(msg) } },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isWorking,
                    onClick = {
                        if (isWorking) return@TextButton
                        if (pinInput.length !in 4..6 || !pinInput.all { it in '0'..'9' }) {
                            pinError = errInvalidPin
                            return@TextButton
                        }
                        if (prefs.isPinLockEnabled) {
                            isWorking = true
                            scope.launch {
                                val ok = withContext(Dispatchers.Default) { onVerifyCurrentPin(currentPinInput) }
                                isWorking = false
                                if (ok) {
                                    onSetPin(pinInput)
                                    showPinDialog = false
                                } else {
                                    pinError = errWrongCurrent
                                }
                            }
                        } else {
                            isWorking = true
                            onSetPin(pinInput)
                            showPinDialog = false
                        }
                    }
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(enabled = !isWorking, onClick = { showPinDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (showRemovePinConfirm) {
        var currentPinInput by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf<String?>(null) }
        var isWorking by remember { mutableStateOf(false) }
        val errWrongCurrent = stringResource(R.string.error_wrong_current_pin)
        AlertDialog(
            onDismissRequest = { if (!isWorking) showRemovePinConfirm = false },
            title = { Text(stringResource(R.string.confirm_remove_pin_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(stringResource(R.string.confirm_remove_pin_message))
                    OutlinedTextField(
                        value = currentPinInput,
                        onValueChange = {
                            if (it.length <= 6 && it.all { ch -> ch in '0'..'9' }) {
                                currentPinInput = it
                                pinError = null
                            }
                        },
                        label = { Text(stringResource(R.string.current_pin)) },
                        isError = pinError != null,
                        supportingText = pinError?.let { msg -> { Text(msg) } },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isWorking,
                    onClick = {
                        if (isWorking) return@TextButton
                        isWorking = true
                        scope.launch {
                            val ok = withContext(Dispatchers.Default) { onVerifyCurrentPin(currentPinInput) }
                            isWorking = false
                            if (ok) {
                                showRemovePinConfirm = false
                                onRemovePin()
                            } else {
                                pinError = errWrongCurrent
                            }
                        }
                    }
                ) { Text(stringResource(R.string.remove_pin), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !isWorking, onClick = { showRemovePinConfirm = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingEncryptUriString?.let { uriStr ->
        var pw by remember { mutableStateOf("") }
        var pwError by remember { mutableStateOf<String?>(null) }
        val errEmptyPw = stringResource(R.string.error_empty_password)
        AlertDialog(
            onDismissRequest = { pendingEncryptUriString = null },
            title = { Text(stringResource(R.string.export_encrypted_backup)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = pw,
                        onValueChange = {
                            pw = it
                            pwError = null
                        },
                        label = { Text(stringResource(R.string.backup_password)) },
                        isError = pwError != null,
                        supportingText = pwError?.let { msg -> { Text(msg) } },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pw.isEmpty()) {
                        pwError = errEmptyPw
                        return@TextButton
                    }
                    pendingEncryptUriString = null
                    onExportEncrypted(Uri.parse(uriStr), pw)
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingEncryptUriString = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingJsonRestoreUriString?.let { uriStr ->
        AlertDialog(
            onDismissRequest = { pendingJsonRestoreUriString = null },
            title = { Text(stringResource(R.string.confirm_restore_title)) },
            text = { Text(stringResource(R.string.confirm_restore_message)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingJsonRestoreUriString = null
                    onImportJson(Uri.parse(uriStr))
                }) { Text(stringResource(R.string.confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingJsonRestoreUriString = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingDecryptUriString?.let { uriStr ->
        var pw by remember { mutableStateOf("") }
        var pwError by remember { mutableStateOf<String?>(null) }
        val errEmptyPw = stringResource(R.string.error_empty_password)
        AlertDialog(
            onDismissRequest = { pendingDecryptUriString = null },
            title = { Text(stringResource(R.string.confirm_restore_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(stringResource(R.string.confirm_restore_message), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = pw,
                        onValueChange = {
                            pw = it
                            pwError = null
                        },
                        label = { Text(stringResource(R.string.backup_password)) },
                        isError = pwError != null,
                        supportingText = pwError?.let { msg -> { Text(msg) } },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pw.isEmpty()) {
                        pwError = errEmptyPw
                        return@TextButton
                    }
                    pendingDecryptUriString = null
                    onImportEncrypted(Uri.parse(uriStr), pw)
                }) { Text(stringResource(R.string.confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDecryptUriString = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingDeleteRate?.let { rate ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRate = null },
            title = { Text(stringResource(R.string.confirm_delete_generic_title)) },
            text = { Text(stringResource(R.string.confirm_delete_generic_message, "${rate.fromCurrency} → ${rate.toCurrency}")) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteRate = null
                    onDeleteExchangeRate(rate)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRate = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingDeleteCurrencyCode?.let { code ->
        AlertDialog(
            onDismissRequest = { pendingDeleteCurrencyCode = null },
            title = { Text(stringResource(R.string.confirm_delete_generic_title)) },
            text = { Text(stringResource(R.string.confirm_delete_generic_message, code)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteCurrencyCode = null
                    onDeleteCustomCurrency(code)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteCurrencyCode = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingDeleteRule?.let { rule ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRuleId = null },
            title = { Text(stringResource(R.string.confirm_delete_generic_title)) },
            text = { Text(stringResource(R.string.confirm_delete_generic_message, rule.title)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteRuleId = null
                    onDeleteRecurringRule(rule)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRuleId = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun frequencyLabel(freq: RecurrenceFrequency): String = when (freq) {
    RecurrenceFrequency.DAILY -> stringResource(R.string.freq_daily)
    RecurrenceFrequency.WEEKLY -> stringResource(R.string.freq_weekly)
    RecurrenceFrequency.BIWEEKLY -> stringResource(R.string.freq_biweekly)
    RecurrenceFrequency.MONTHLY -> stringResource(R.string.freq_monthly)
    RecurrenceFrequency.YEARLY -> stringResource(R.string.freq_yearly)
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun ActionRow(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(label)
    }
}

@Composable
private fun AddExchangeRateDialog(
    defaultTo: String,
    onSave: (String, String, BigDecimal) -> Unit,
    onDismiss: () -> Unit
) {
    var from by rememberSaveable { mutableStateOf("USD") }
    var to by rememberSaveable { mutableStateOf(if (defaultTo == "USD") "EUR" else defaultTo) }
    var rateText by rememberSaveable { mutableStateOf("") }
    var rateError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    val errInvalidRate = stringResource(R.string.error_invalid_rate)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.exchange_rates)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = from,
                    onValueChange = {
                        from = it.uppercase()
                        rateError = null
                    },
                    label = { Text(stringResource(R.string.from_currency_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = to,
                    onValueChange = {
                        to = it.uppercase()
                        rateError = null
                    },
                    label = { Text(stringResource(R.string.to_currency_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = rateText,
                    onValueChange = {
                        rateText = it
                        rateError = null
                    },
                    label = { Text("1 $from = ? $to") },
                    isError = rateError != null,
                    supportingText = rateError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSaving,
                onClick = {
                    if (isSaving) return@TextButton
                    val cleanFrom = from.trim().uppercase()
                    val cleanTo = to.trim().uppercase()
                    val bd = MoneyMath.parseExchangeRate(rateText)
                    if (cleanFrom.isEmpty() || cleanTo.isEmpty() || cleanFrom == cleanTo || bd == null || bd <= BigDecimal.ZERO) {
                        rateError = errInvalidRate
                        return@TextButton
                    }
                    isSaving = true
                    onSave(cleanFrom, cleanTo, bd)
                }
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun AddCustomCurrencyDialog(
    onSave: (String, String, String, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var code by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var symbol by rememberSaveable { mutableStateOf("") }
    var decimals by rememberSaveable { mutableIntStateOf(2) }
    var codeError by remember { mutableStateOf<String?>(null) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    val errRequired = stringResource(R.string.error_required_field)
    val decDesc = stringResource(R.string.decrease)
    val incDesc = stringResource(R.string.increase)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.custom_currencies)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it.uppercase().take(8)
                        codeError = null
                    },
                    label = { Text(stringResource(R.string.currency_code_hint)) },
                    isError = codeError != null,
                    supportingText = codeError?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = null
                    },
                    label = { Text(stringResource(R.string.name)) },
                    isError = nameError != null,
                    supportingText = nameError?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = symbol,
                    onValueChange = { symbol = it },
                    label = { Text(stringResource(R.string.currency_symbol)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        pluralStringResource(R.plurals.decimals_count, decimals, decimals),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { decimals = (decimals - 1).coerceAtLeast(0) },
                        modifier = Modifier.semantics { contentDescription = decDesc }
                    ) { Text("-") }
                    OutlinedButton(
                        onClick = { decimals = (decimals + 1).coerceAtMost(8) },
                        modifier = Modifier.semantics { contentDescription = incDesc }
                    ) { Text("+") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSaving,
                onClick = {
                    if (isSaving) return@TextButton
                    if (code.isBlank()) {
                        codeError = errRequired
                        return@TextButton
                    }
                    if (name.isBlank()) {
                        nameError = errRequired
                        return@TextButton
                    }
                    isSaving = true
                    onSave(code.trim(), name.trim(), symbol.ifBlank { code.trim() }, decimals)
                }
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddRecurringRuleDialog(
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    customCurrencies: List<CurrencyInfo>,
    onSave: (RecurringRuleEntity) -> Unit,
    onDismiss: () -> Unit
) {
    var title by rememberSaveable { mutableStateOf("") }
    var txTypeName by rememberSaveable { mutableStateOf(TransactionType.EXPENSE.name) }
    val txType = if (txTypeName == TransactionType.INCOME.name) TransactionType.INCOME else TransactionType.EXPENSE
    var amountText by rememberSaveable { mutableStateOf("") }
    var frequencyName by rememberSaveable { mutableStateOf(RecurrenceFrequency.MONTHLY.name) }
    val frequency = remember(frequencyName) {
        RecurrenceFrequency.entries.firstOrNull { it.name == frequencyName } ?: RecurrenceFrequency.MONTHLY
    }
    var autoPost by rememberSaveable { mutableStateOf(true) }
    var selectedAccountId by rememberSaveable { mutableLongStateOf(accounts.firstOrNull()?.id ?: 0L) }
    val selectedAcc = accounts.firstOrNull { it.id == selectedAccountId } ?: accounts.firstOrNull()
    val selectedCurr = CurrencyCatalog.find(selectedAcc?.currencyCode ?: "USD", customCurrencies)

    val matchingCats = remember(categories, txType) {
        val targetKind = if (txType == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        categories.filter {
            it.kind == targetKind &&
                it.parentId == null && !it.isArchived
        }
    }
    var selectedCategoryId by rememberSaveable(txTypeName) { mutableStateOf(matchingCats.firstOrNull()?.id) }

    var titleError by remember { mutableStateOf<String?>(null) }
    var amountError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    val errRequired = stringResource(R.string.error_required_field)
    val errInvalidAmount = stringResource(R.string.error_invalid_amount)
    val errNoAccount = stringResource(R.string.error_no_account)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_recurring)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (accounts.isEmpty()) {
                    Text(errNoAccount, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        titleError = null
                    },
                    label = { Text(stringResource(R.string.name)) },
                    isError = titleError != null,
                    supportingText = titleError?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = {
                        amountText = it
                        amountError = null
                    },
                    label = { Text("${stringResource(R.string.amount)} (${selectedCurr.code})") },
                    isError = amountError != null,
                    supportingText = amountError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(TransactionType.EXPENSE to R.string.expense, TransactionType.INCOME to R.string.income).forEach { (t, res) ->
                        FilterChip(
                            selected = txType == t,
                            onClick = {
                                txTypeName = t.name
                                val nextKind = if (t == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                                selectedCategoryId = categories.firstOrNull {
                                    it.kind == nextKind && it.parentId == null && !it.isArchived
                                }?.id
                            },
                            label = { Text(stringResource(res)) }
                        )
                    }
                }
                Text(stringResource(R.string.frequency), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RecurrenceFrequency.entries.forEach { freq ->
                        FilterChip(
                            selected = frequency == freq,
                            onClick = { frequencyName = freq.name },
                            label = { Text(frequencyLabel(freq)) }
                        )
                    }
                }
                if (accounts.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.forEach { acc ->
                            FilterChip(
                                selected = selectedAccountId == acc.id,
                                onClick = {
                                    selectedAccountId = acc.id
                                    amountError = null
                                },
                                label = { Text("${acc.name} (${acc.currencyCode})") }
                            )
                        }
                    }
                }
                if (matchingCats.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        matchingCats.forEach { cat ->
                            FilterChip(selected = selectedCategoryId == cat.id, onClick = { selectedCategoryId = cat.id }, label = { Text(cat.name) })
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(if (autoPost) R.string.auto_post else R.string.remind_to_confirm),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = autoPost, onCheckedChange = { autoPost = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSaving && accounts.isNotEmpty(),
                onClick = {
                    if (isSaving) return@TextButton
                    if (title.isBlank()) {
                        titleError = errRequired
                        return@TextButton
                    }
                    val acc = selectedAcc ?: run {
                        amountError = errNoAccount
                        return@TextButton
                    }
                    val curr = CurrencyCatalog.find(acc.currencyCode, customCurrencies)
                    val amtMinor = MoneyMath.parseToMinorUnits(amountText, curr.decimals)
                    if (amtMinor == null || amtMinor <= 0L) {
                        amountError = errInvalidAmount
                        return@TextButton
                    }
                    isSaving = true
                    onSave(
                        RecurringRuleEntity(
                            title = title.trim(),
                            type = txType,
                            accountId = acc.id,
                            categoryId = selectedCategoryId,
                            amountMinor = amtMinor,
                            currencyCode = acc.currencyCode,
                            frequency = frequency,
                            nextDueMillis = System.currentTimeMillis() + 86_400_000L,
                            autoPost = autoPost
                        )
                    )
                }
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}
