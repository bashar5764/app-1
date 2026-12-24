package io.openmoney.app.ui.screens.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.AccountType
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.repository.PersonWithBalance
import io.openmoney.app.ui.components.ColorPickerGrid
import io.openmoney.app.ui.components.CurrencyPickerDialog
import io.openmoney.app.ui.components.IconPickerGrid
import io.openmoney.app.ui.theme.IconsCatalog
import io.openmoney.app.ui.theme.LocalFinanceColors
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountsScreen(
    accounts: List<AccountEntity>,
    persons: List<PersonWithBalance>,
    totalNetWorthBaseMinor: Long,
    perCurrencyTotals: Map<String, Long>,
    missingRateCurrencies: Set<String> = emptySet(),
    baseCurrency: CurrencyInfo,
    customCurrencies: List<CurrencyInfo>,
    privacyMode: Boolean,
    onTogglePrivacy: () -> Unit,
    onSaveAccount: (AccountEntity) -> Unit,
    onArchiveAccount: (Long, Boolean) -> Unit,
    onDeleteAccount: (Long) -> Unit,
    onQuickTransferFrom: (Long) -> Unit,
    onSavePerson: (PersonEntity) -> Unit,
    onDeletePerson: (PersonEntity) -> Unit,
    onRecordPersonEntry: (
        personId: Long,
        direction: DebtDirection,
        amountMinor: Long,
        currencyCode: String,
        note: String,
        moveMoney: Boolean,
        accountId: Long?
    ) -> Unit,
    onDeletePersonEntry: (Long) -> Unit
) {
    val financeColors = LocalFinanceColors.current
    var showAddAccount by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AccountEntity?>(null) }
    var showAddPerson by remember { mutableStateOf(false) }
    var activePersonId by remember { mutableStateOf<Long?>(null) }
    val activePersonForEntry = remember(activePersonId, persons) {
        activePersonId?.let { id -> persons.firstOrNull { it.person.id == id } }
    }

    val activeAccounts = remember(accounts) { accounts.filter { !it.isArchived } }
    val regularAccounts = remember(activeAccounts) { activeAccounts.filter { it.type == AccountType.REGULAR } }
    val savingsAccounts = remember(activeAccounts) { activeAccounts.filter { it.type == AccountType.SAVINGS } }
    val creditAccounts = remember(activeAccounts) { activeAccounts.filter { it.type == AccountType.CREDIT_CARD } }
    val debtAccounts = remember(activeAccounts) { activeAccounts.filter { it.type == AccountType.DEBT } }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Hero Net Worth Card
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onTogglePrivacy() }
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.net_worth),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                    Text(
                        text = MoneyMath.format(totalNetWorthBaseMinor, baseCurrency, privacyHidden = privacyMode),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (missingRateCurrencies.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.missing_rate_warning, missingRateCurrencies.joinToString(", ")),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (perCurrencyTotals.size > 1) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            perCurrencyTotals.forEach { (code, minor) ->
                                val curr = CurrencyCatalog.find(code, customCurrencies)
                                AssistChip(
                                    onClick = {},
                                    label = {
                                        Text(
                                            "$code: ${MoneyMath.format(minor, curr, privacyHidden = privacyMode)}",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showAddAccount = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.add_account))
                        }
                        OutlinedButton(onClick = { showAddPerson = true }) {
                            Icon(Icons.Rounded.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.add_person))
                        }
                    }
                }
            }
        }

        // Regular Accounts
        if (regularAccounts.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.regular_accounts)) }
            items(regularAccounts, key = { it.id }) { acc ->
                AccountCard(
                    account = acc,
                    currency = CurrencyCatalog.find(acc.currencyCode, customCurrencies),
                    privacyMode = privacyMode,
                    onClick = { editingAccount = acc },
                    onQuickTransfer = { onQuickTransferFrom(acc.id) }
                )
            }
        }

        // Savings Goals
        if (savingsAccounts.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.savings_goals)) }
            items(savingsAccounts, key = { it.id }) { acc ->
                AccountCard(
                    account = acc,
                    currency = CurrencyCatalog.find(acc.currencyCode, customCurrencies),
                    privacyMode = privacyMode,
                    onClick = { editingAccount = acc },
                    onQuickTransfer = { onQuickTransferFrom(acc.id) }
                )
            }
        }

        // Credit Cards
        if (creditAccounts.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.credit_cards)) }
            items(creditAccounts, key = { it.id }) { acc ->
                AccountCard(
                    account = acc,
                    currency = CurrencyCatalog.find(acc.currencyCode, customCurrencies),
                    privacyMode = privacyMode,
                    onClick = { editingAccount = acc },
                    onQuickTransfer = { onQuickTransferFrom(acc.id) }
                )
            }
        }

        // Dedicated Debt Accounts + Per-Person IOU Ledger
        if (debtAccounts.isNotEmpty() || persons.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.debts_and_people)) }
            items(debtAccounts, key = { "debt_${it.id}" }) { acc ->
                AccountCard(
                    account = acc,
                    currency = CurrencyCatalog.find(acc.currencyCode, customCurrencies),
                    privacyMode = privacyMode,
                    onClick = { editingAccount = acc },
                    onQuickTransfer = { onQuickTransferFrom(acc.id) }
                )
            }
            items(persons, key = { "person_${it.person.id}" }) { p ->
                val curr = CurrencyCatalog.find(p.person.currencyCode, customCurrencies)
                val statusLabel = when {
                    p.netBalanceMinor > 0L -> stringResource(R.string.they_owe_me)
                    p.netBalanceMinor < 0L -> stringResource(R.string.i_owe)
                    else -> stringResource(R.string.settled)
                }
                val statusColor = when {
                    p.netBalanceMinor > 0L -> financeColors.debtPositive
                    p.netBalanceMinor < 0L -> financeColors.debtNegative
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Card(
                    onClick = { activePersonId = p.person.id },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(p.person.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "$statusLabel • ${p.entries.size} entries",
                                style = MaterialTheme.typography.bodySmall,
                                color = statusColor
                            )
                        }
                        Text(
                            text = MoneyMath.format(abs(p.netBalanceMinor), curr, privacyHidden = privacyMode),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = statusColor
                        )
                    }
                }
            }
        }
    }

    if (showAddAccount) {
        AccountEditDialog(
            account = null,
            defaultCurrency = baseCurrency.code,
            customCurrencies = customCurrencies,
            onSave = {
                onSaveAccount(it)
                showAddAccount = false
            },
            onArchive = null,
            onDelete = null,
            onDismiss = { showAddAccount = false }
        )
    }

    editingAccount?.let { acc ->
        AccountEditDialog(
            account = acc,
            defaultCurrency = acc.currencyCode,
            customCurrencies = customCurrencies,
            onSave = {
                onSaveAccount(it)
                editingAccount = null
            },
            onArchive = {
                onArchiveAccount(acc.id, !acc.isArchived)
                editingAccount = null
            },
            onDelete = {
                onDeleteAccount(acc.id)
                editingAccount = null
            },
            onDismiss = { editingAccount = null }
        )
    }

    if (showAddPerson) {
        AddPersonDialog(
            defaultCurrency = baseCurrency.code,
            customCurrencies = customCurrencies,
            onSave = {
                onSavePerson(it)
                showAddPerson = false
            },
            onDismiss = { showAddPerson = false }
        )
    }

    activePersonForEntry?.let { personWithBalance ->
        PersonDebtDialog(
            personWithBalance = personWithBalance,
            accounts = activeAccounts,
            currency = CurrencyCatalog.find(personWithBalance.person.currencyCode, customCurrencies),
            privacyMode = privacyMode,
            onRecordEntry = { dir, amtMinor, note, moveMoney, accId ->
                onRecordPersonEntry(
                    personWithBalance.person.id,
                    dir,
                    amtMinor,
                    personWithBalance.person.currencyCode,
                    note,
                    moveMoney,
                    accId
                )
                activePersonId = null
            },
            onDeleteEntry = onDeletePersonEntry,
            onDeletePerson = {
                onDeletePerson(personWithBalance.person)
                activePersonId = null
            },
            onDismiss = { activePersonId = null }
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun AccountCard(
    account: AccountEntity,
    currency: CurrencyInfo,
    privacyMode: Boolean,
    onClick: () -> Unit,
    onQuickTransfer: () -> Unit
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(account.colorHex)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = IconsCatalog.resolve(account.iconKey),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(account.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val subtitle = buildList {
                        add(account.currencyCode)
                        if (account.excludeFromTotal) add("Excluded")
                        if (account.type == AccountType.CREDIT_CARD && account.dueDayOfMonth != null) {
                            add("Due day ${account.dueDayOfMonth}")
                        }
                    }.joinToString(" • ")
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    text = MoneyMath.format(account.currentBalanceMinor, currency, privacyHidden = privacyMode),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (account.currentBalanceMinor < 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                IconButton(onClick = onQuickTransfer) {
                    Icon(Icons.Rounded.SwapHoriz, contentDescription = stringResource(R.string.transfer))
                }
            }

            // Savings Goal Progress Bar
            if (account.type == AccountType.SAVINGS && (account.targetAmountMinor ?: 0L) > 0L) {
                val target = account.targetAmountMinor!!
                val fraction = (account.currentBalanceMinor.toFloat() / target.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                    Text(
                        "${stringResource(R.string.target_goal)}: ${MoneyMath.format(target, currency, privacyHidden = privacyMode)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Credit Limit Utilization Bar
            if (account.type == AccountType.CREDIT_CARD && (account.creditLimitMinor ?: 0L) > 0L) {
                val limit = account.creditLimitMinor!!
                val used = (-account.currentBalanceMinor).coerceAtLeast(0L)
                val fraction = (used.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    color = if (fraction > 0.8f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Text(
                    "${stringResource(R.string.credit_limit)}: ${MoneyMath.format(limit, currency, privacyHidden = privacyMode)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountEditDialog(
    account: AccountEntity?,
    defaultCurrency: String,
    customCurrencies: List<CurrencyInfo>,
    onSave: (AccountEntity) -> Unit,
    onArchive: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(account?.name ?: "") }
    var type by remember { mutableStateOf(account?.type ?: AccountType.REGULAR) }
    var currencyCode by remember { mutableStateOf(account?.currencyCode ?: defaultCurrency) }
    val currInfo = CurrencyCatalog.find(currencyCode, customCurrencies)
    var initialText by remember {
        mutableStateOf(
            if (account != null) MoneyMath.formatPlainMajor(account.initialBalanceMinor, currInfo.decimals) else "0"
        )
    }
    var targetText by remember {
        mutableStateOf(
            account?.targetAmountMinor?.let { MoneyMath.formatPlainMajor(it, currInfo.decimals) } ?: ""
        )
    }
    var creditLimitText by remember {
        mutableStateOf(
            account?.creditLimitMinor?.let { MoneyMath.formatPlainMajor(it, currInfo.decimals) } ?: ""
        )
    }
    var dueDayText by remember { mutableStateOf(account?.dueDayOfMonth?.toString() ?: "") }
    var excludeFromTotal by remember { mutableStateOf(account?.excludeFromTotal ?: false) }
    var iconKey by remember { mutableStateOf(account?.iconKey ?: "wallet") }
    var colorHex by remember { mutableLongStateOf(account?.colorHex ?: 0xFF0E6B58L) }
    var showCurrencyPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(if (account == null) R.string.add_account else R.string.edit_account))
                Row {
                    if (onArchive != null) {
                        IconButton(onClick = onArchive) {
                            Icon(Icons.Rounded.Archive, contentDescription = stringResource(R.string.archive_account))
                        }
                    }
                    if (onDelete != null) {
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(stringResource(R.string.account_type), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        AccountType.REGULAR to R.string.type_regular,
                        AccountType.SAVINGS to R.string.type_savings,
                        AccountType.CREDIT_CARD to R.string.type_credit,
                        AccountType.DEBT to R.string.type_debt
                    ).forEach { (t, res) ->
                        FilterChip(
                            selected = type == t,
                            onClick = { type = t },
                            label = { Text(stringResource(res)) }
                        )
                    }
                }
                OutlinedButton(
                    onClick = { showCurrencyPicker = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("${stringResource(R.string.currency)}: ${currInfo.code} (${currInfo.symbol})")
                }
                if (account != null) {
                    Text(
                        text = stringResource(R.string.currency_locked_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(
                    value = initialText,
                    onValueChange = { initialText = it },
                    label = { Text(stringResource(R.string.initial_balance)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (type == AccountType.SAVINGS) {
                    OutlinedTextField(
                        value = targetText,
                        onValueChange = { targetText = it },
                        label = { Text(stringResource(R.string.target_goal)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (type == AccountType.CREDIT_CARD) {
                    OutlinedTextField(
                        value = creditLimitText,
                        onValueChange = { creditLimitText = it },
                        label = { Text(stringResource(R.string.credit_limit)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = dueDayText,
                        onValueChange = { dueDayText = it.filter { ch -> ch.isDigit() } },
                        label = { Text(stringResource(R.string.due_day_of_month)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.exclude_from_total), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = excludeFromTotal, onCheckedChange = { excludeFromTotal = it })
                }
                Text(stringResource(R.string.color), style = MaterialTheme.typography.labelMedium)
                ColorPickerGrid(selectedColorHex = colorHex, onSelect = { colorHex = it })
                Text(stringResource(R.string.icon), style = MaterialTheme.typography.labelMedium)
                IconPickerGrid(selectedIconKey = iconKey, accentColor = Color(colorHex), onSelect = { iconKey = it })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val trimmed = name.trim()
                if (trimmed.isEmpty()) return@TextButton
                val initMinor = MoneyMath.parseToMinorUnits(initialText, currInfo.decimals) ?: 0L
                val targetMinor = if (type == AccountType.SAVINGS) MoneyMath.parseToMinorUnits(targetText, currInfo.decimals) else null
                val limitMinor = if (type == AccountType.CREDIT_CARD) MoneyMath.parseToMinorUnits(creditLimitText, currInfo.decimals) else null
                val dueDay = if (type == AccountType.CREDIT_CARD) dueDayText.toIntOrNull()?.coerceIn(1, 31) else null
                onSave(
                    (account ?: AccountEntity(name = trimmed)).copy(
                        name = trimmed,
                        type = type,
                        currencyCode = currInfo.code,
                        initialBalanceMinor = initMinor,
                        targetAmountMinor = targetMinor,
                        creditLimitMinor = limitMinor,
                        dueDayOfMonth = dueDay,
                        iconKey = iconKey,
                        colorHex = colorHex,
                        excludeFromTotal = excludeFromTotal
                    )
                )
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )

    if (showCurrencyPicker) {
        CurrencyPickerDialog(
            currencies = CurrencyCatalog.all(customCurrencies),
            selectedCode = currencyCode,
            onSelect = { currencyCode = it.code },
            onDismiss = { showCurrencyPicker = false }
        )
    }
}

@Composable
private fun AddPersonDialog(
    defaultCurrency: String,
    customCurrencies: List<CurrencyInfo>,
    onSave: (PersonEntity) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var currencyCode by remember { mutableStateOf(defaultCurrency) }
    var showCurrencyPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_person)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.note)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = { showCurrencyPicker = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("${stringResource(R.string.currency)}: $currencyCode")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val trimmed = name.trim()
                if (trimmed.isNotEmpty()) {
                    onSave(PersonEntity(name = trimmed, note = note.trim(), currencyCode = currencyCode))
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )

    if (showCurrencyPicker) {
        CurrencyPickerDialog(
            currencies = CurrencyCatalog.all(customCurrencies),
            selectedCode = currencyCode,
            onSelect = { currencyCode = it.code },
            onDismiss = { showCurrencyPicker = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonDebtDialog(
    personWithBalance: PersonWithBalance,
    accounts: List<AccountEntity>,
    currency: CurrencyInfo,
    privacyMode: Boolean,
    onRecordEntry: (DebtDirection, Long, String, Boolean, Long?) -> Unit,
    onDeleteEntry: (Long) -> Unit,
    onDeletePerson: () -> Unit,
    onDismiss: () -> Unit
) {
    var direction by remember { mutableStateOf(DebtDirection.THEY_OWE) }
    var amountText by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var moveMoney by remember { mutableStateOf(true) }
    var selectedAccountId by remember { mutableStateOf(accounts.firstOrNull()?.id) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(personWithBalance.person.name)
                IconButton(onClick = onDeletePerson) {
                    Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = direction == DebtDirection.THEY_OWE,
                        onClick = { direction = DebtDirection.THEY_OWE },
                        label = { Text(stringResource(R.string.debt_lent)) }
                    )
                    FilterChip(
                        selected = direction == DebtDirection.I_OWE,
                        onClick = { direction = DebtDirection.I_OWE },
                        label = { Text(stringResource(R.string.debt_borrowed)) }
                    )
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("${stringResource(R.string.amount)} (${currency.code})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.note)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(if (moveMoney) R.string.move_account_money else R.string.note_only_iou),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = moveMoney, onCheckedChange = { moveMoney = it })
                }
                if (moveMoney && accounts.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.forEach { acc ->
                            FilterChip(
                                selected = selectedAccountId == acc.id,
                                onClick = { selectedAccountId = acc.id },
                                label = { Text("${acc.name} (${acc.currencyCode})") }
                            )
                        }
                    }
                }
                if (personWithBalance.entries.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    personWithBalance.entries.forEach { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${if (entry.direction == DebtDirection.THEY_OWE) "+" else "-"}${MoneyMath.format(entry.amountMinor, currency, privacyHidden = privacyMode)}",
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (entry.note.isNotBlank()) {
                                    Text(entry.note, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            IconButton(onClick = { onDeleteEntry(entry.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val minor = MoneyMath.parseToMinorUnits(amountText, currency.decimals) ?: 0L
                if (minor > 0L) {
                    onRecordEntry(direction, minor, note.trim(), moveMoney, selectedAccountId)
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}
