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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    var showCurrencyPicker by remember { mutableStateOf(false) }
    var showExchangeRateDialog by remember { mutableStateOf(false) }
    var showCustomCurrencyDialog by remember { mutableStateOf(false) }
    var showAddRecurringDialog by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var pendingEncryptPassword by remember { mutableStateOf<String?>(null) }
    var showEncryptPasswordDialog by remember { mutableStateOf(false) }
    var pendingDecryptUri by remember { mutableStateOf<Uri?>(null) }

    // SAF Launchers
    val exportJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(onExportJson)
    }
    val importJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onImportJson)
    }
    val exportEncLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pw = pendingEncryptPassword
        if (uri != null && !pw.isNullOrEmpty()) {
            onExportEncrypted(uri, pw)
        }
        pendingEncryptPassword = null
    }
    val importEncLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingDecryptUri = uri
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
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            onConfigureAutoBackup(treeUri.toString(), true, prefs.autoBackupRetention)
        }
    }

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
            // 1. Appearance & Language
            item {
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
                        Text(stringResource(R.string.dynamic_color), style = MaterialTheme.typography.bodyMedium)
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

            // 2. Currency, Exchange Rates, Custom Currencies & Payday
            item {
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
                        Text("${stringResource(R.string.month_start_day)}: ${prefs.monthStartDay}", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(onClick = { onSetMonthStartDay((prefs.monthStartDay - 1).coerceAtLeast(1)) }) { Text("-") }
                            OutlinedButton(onClick = { onSetMonthStartDay((prefs.monthStartDay + 1).coerceAtMost(28)) }) { Text("+") }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.exchange_rates), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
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
                            Text("1 ${rate.fromCurrency} = ${rate.rateDecimal} ${rate.toCurrency}", style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { onDeleteExchangeRate(rate) }) {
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
                        Text(stringResource(R.string.custom_currencies), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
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
                            Text("${cc.code} (${cc.symbol}) — ${cc.name}", style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { onDeleteCustomCurrency(cc.code) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // 3. Recurring & Scheduled Rules
            item {
                SettingsSectionCard(stringResource(R.string.recurring_transactions)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${recurringRules.size} rules", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { showAddRecurringDialog = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.add_recurring))
                        }
                    }
                    recurringRules.forEach { rule ->
                        val curr = CurrencyCatalog.find(rule.currencyCode, customCurrencies)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rule.title, fontWeight = FontWeight.Medium)
                                Text(
                                    "${MoneyMath.format(rule.amountMinor, curr)} • ${rule.frequency.name} • ${if (rule.autoPost) "Auto" else "Remind"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDeleteRecurringRule(rule) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // 4. Security & Privacy
            item {
                SettingsSectionCard(stringResource(R.string.section_security)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.app_lock_pin), style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showPinDialog = true }) {
                                Text(stringResource(R.string.set_pin))
                            }
                            if (prefs.isPinLockEnabled) {
                                TextButton(onClick = onRemovePin) { Text(stringResource(R.string.remove_pin)) }
                            }
                        }
                    }
                    if (prefs.isPinLockEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(R.string.biometric_unlock), style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = prefs.biometricEnabled, onCheckedChange = onSetBiometric)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.privacy_mode), style = MaterialTheme.typography.bodyMedium)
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

            // 5. Backup, Migration & Ledger Integrity
            item {
                SettingsSectionCard(stringResource(R.string.section_data)) {
                    ActionRow(stringResource(R.string.export_json_backup)) {
                        exportJsonLauncher.launch("openmoney_backup.json")
                    }
                    ActionRow(stringResource(R.string.import_json_backup)) {
                        importJsonLauncher.launch(arrayOf("application/json", "text/*"))
                    }
                    ActionRow(stringResource(R.string.export_encrypted_backup)) {
                        showEncryptPasswordDialog = true
                    }
                    ActionRow(stringResource(R.string.import_encrypted_backup)) {
                        importEncLauncher.launch(arrayOf("*/*"))
                    }
                    ActionRow(stringResource(R.string.export_sqlite_backup)) {
                        exportSqliteLauncher.launch("openmoney.db")
                    }
                    HorizontalDivider()
                    ActionRow(stringResource(R.string.export_csv)) {
                        exportCsvLauncher.launch("openmoney_transactions.csv")
                    }
                    ActionRow(stringResource(R.string.import_csv)) {
                        importCsvLauncher.launch(arrayOf("text/*", "text/csv", "application/octet-stream"))
                    }
                    ActionRow(stringResource(R.string.import_1money_csv)) {
                        import1MoneyLauncher.launch(arrayOf("text/*", "text/csv", "application/octet-stream"))
                    }
                    HorizontalDivider()
                    ActionRow(
                        label = "${stringResource(R.string.auto_backup_folder)}: ${if (prefs.autoBackupEnabled) "Active (keep ${prefs.autoBackupRetention})" else "Not set"}"
                    ) {
                        autoBackupFolderLauncher.launch(null)
                    }
                    if (prefs.autoBackupEnabled) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(3, 7, 14, 30).forEach { count ->
                                FilterChip(
                                    selected = prefs.autoBackupRetention == count,
                                    onClick = { onConfigureAutoBackup(prefs.autoBackupTreeUri, true, count) },
                                    label = { Text("Keep $count") }
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.recalculate_balances), fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(stringResource(R.string.recalculate_balances_desc)) },
                        leadingContent = { Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        modifier = Modifier.clickable { onRecalculateBalances() }
                    )
                }
            }

            // 6. About
            item {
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
            baseCurrency = CurrencyCatalog.find(prefs.baseCurrency, customCurrencies),
            onSave = {
                onSaveRecurringRule(it)
                showAddRecurringDialog = false
            },
            onDismiss = { showAddRecurringDialog = false }
        )
    }

    if (showPinDialog) {
        var pinInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text(stringResource(R.string.set_pin)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) pinInput = it },
                        label = { Text("4–6") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pinInput.length >= 4) {
                        onSetPin(pinInput)
                        showPinDialog = false
                    }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (showEncryptPasswordDialog) {
        var pw by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showEncryptPasswordDialog = false },
            title = { Text(stringResource(R.string.export_encrypted_backup)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = pw,
                        onValueChange = { pw = it },
                        label = { Text(stringResource(R.string.backup_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pw.isNotEmpty()) {
                        pendingEncryptPassword = pw
                        showEncryptPasswordDialog = false
                        exportEncLauncher.launch("openmoney_encrypted.omenc")
                    }
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showEncryptPasswordDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingDecryptUri?.let { uri ->
        var pw by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingDecryptUri = null },
            title = { Text(stringResource(R.string.import_encrypted_backup)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = pw,
                        onValueChange = { pw = it },
                        label = { Text(stringResource(R.string.backup_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pw.isNotEmpty()) {
                        onImportEncrypted(uri, pw)
                        pendingDecryptUri = null
                    }
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDecryptUri = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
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
    var from by remember { mutableStateOf("USD") }
    var to by remember { mutableStateOf(if (defaultTo == "USD") "EUR" else defaultTo) }
    var rateText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.exchange_rates)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = from, onValueChange = { from = it.uppercase() }, label = { Text(stringResource(R.string.from_currency_hint)) }, singleLine = true)
                OutlinedTextField(value = to, onValueChange = { to = it.uppercase() }, label = { Text(stringResource(R.string.to_currency_hint)) }, singleLine = true)
                OutlinedTextField(value = rateText, onValueChange = { rateText = it }, label = { Text("1 $from = ? $to") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val bd = runCatching { BigDecimal(rateText.trim()) }.getOrNull()
                if (from.isNotBlank() && to.isNotBlank() && bd != null && bd > BigDecimal.ZERO) {
                    onSave(from.trim(), to.trim(), bd)
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun AddCustomCurrencyDialog(
    onSave: (String, String, String, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var symbol by remember { mutableStateOf("") }
    var decimals by remember { mutableIntStateOf(2) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.custom_currencies)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = code, onValueChange = { code = it.uppercase().take(8) }, label = { Text(stringResource(R.string.currency_code_hint)) }, singleLine = true)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true)
                OutlinedTextField(value = symbol, onValueChange = { symbol = it }, label = { Text(stringResource(R.string.currency_symbol)) }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Decimals: $decimals")
                    OutlinedButton(onClick = { decimals = (decimals - 1).coerceAtLeast(0) }) { Text("-") }
                    OutlinedButton(onClick = { decimals = (decimals + 1).coerceAtMost(8) }) { Text("+") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (code.isNotBlank() && name.isNotBlank()) {
                    onSave(code.trim(), name.trim(), symbol.ifBlank { code.trim() }, decimals)
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddRecurringRuleDialog(
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    baseCurrency: CurrencyInfo,
    onSave: (RecurringRuleEntity) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf("") }
    var txType by remember { mutableStateOf(TransactionType.EXPENSE) }
    var amountText by remember { mutableStateOf("") }
    var frequency by remember { mutableStateOf(RecurrenceFrequency.MONTHLY) }
    var autoPost by remember { mutableStateOf(true) }
    var selectedAccountId by remember { mutableStateOf(accounts.firstOrNull()?.id ?: 0L) }
    val matchingCats = remember(categories, txType) {
        val targetKind = if (txType == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        categories.filter {
            it.kind == targetKind &&
                it.parentId == null && !it.isArchived
        }
    }
    var selectedCategoryId by remember(txType) { mutableStateOf(matchingCats.firstOrNull()?.id) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_recurring)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true)
                OutlinedTextField(value = amountText, onValueChange = { amountText = it }, label = { Text("${stringResource(R.string.amount)} (${baseCurrency.code})") }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(TransactionType.EXPENSE to R.string.expense, TransactionType.INCOME to R.string.income).forEach { (t, res) ->
                        FilterChip(
                            selected = txType == t,
                            onClick = {
                                txType = t
                                val nextKind = if (t == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                                selectedCategoryId = categories.firstOrNull {
                                    it.kind == nextKind && it.parentId == null && !it.isArchived
                                }?.id
                            },
                            label = { Text(stringResource(res)) }
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RecurrenceFrequency.entries.forEach { freq ->
                        FilterChip(selected = frequency == freq, onClick = { frequency = freq }, label = { Text(freq.name) })
                    }
                }
                if (accounts.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.forEach { acc ->
                            FilterChip(selected = selectedAccountId == acc.id, onClick = { selectedAccountId = acc.id }, label = { Text(acc.name) })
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
                    Text(stringResource(if (autoPost) R.string.auto_post else R.string.remind_to_confirm), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = autoPost, onCheckedChange = { autoPost = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val acc = accounts.firstOrNull { it.id == selectedAccountId } ?: return@TextButton
                val curr = CurrencyCatalog.find(acc.currencyCode)
                val amtMinor = MoneyMath.parseToMinorUnits(amountText, curr.decimals) ?: 0L
                if (title.isNotBlank() && amtMinor > 0L) {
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
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}
