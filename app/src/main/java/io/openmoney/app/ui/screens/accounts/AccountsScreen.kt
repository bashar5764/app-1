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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.AccountType
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.repository.AccountDeleteImpact
import io.openmoney.app.data.repository.PersonWithBalance
import io.openmoney.app.ui.components.ColorPickerGrid
import io.openmoney.app.ui.components.CurrencyPickerDialog
import io.openmoney.app.ui.components.IconPickerGrid
import io.openmoney.app.ui.theme.IconsCatalog
import io.openmoney.app.ui.theme.LocalFinanceColors
import kotlinx.coroutines.launch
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
    onRecordPersonEntry: suspend (
        personId: Long,
        direction: DebtDirection,
        amountMinor: Long,
        currencyCode: String,
        note: String,
        moveMoney: Boolean,
        accountId: Long?
    ) -> Result<Unit>,
    onDeletePersonEntry: (Long) -> Unit,
    onHasTransactionsForAccount: suspend (Long) -> Boolean = { false },
    onLoadAccountDeleteImpact: suspend (Long) -> AccountDeleteImpact = { AccountDeleteImpact(0, 0) },
    onLoadPersonDeleteImpact: suspend (Long) -> Int = { 0 }
) {
    val financeColors = LocalFinanceColors.current
    val locale = LocalConfiguration.current.locales[0]
    var showAddAccount by rememberSaveable { mutableStateOf(false) }
    var editingAccountId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showAddPerson by rememberSaveable { mutableStateOf(false) }
    var activePersonId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showArchived by rememberSaveable { mutableStateOf(false) }

    var pendingDeleteAccountId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingDeleteAccountImpact by remember { mutableStateOf<AccountDeleteImpact?>(null) }
    var pendingDeletePersonId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingDeletePersonImpact by remember { mutableStateOf<Int?>(null) }
    var pendingDeleteEntryId by rememberSaveable { mutableStateOf<Long?>(null) }

    val editingAccount = remember(editingAccountId, accounts) {
        editingAccountId?.let { id -> accounts.firstOrNull { it.id == id } }
    }
    val activePersonForEntry = remember(activePersonId, persons) {
        activePersonId?.let { id -> persons.firstOrNull { it.person.id == id } }
    }
    val pendingDeleteAccount = remember(pendingDeleteAccountId, accounts) {
        pendingDeleteAccountId?.let { id -> accounts.firstOrNull { it.id == id } }
    }
    val pendingDeletePerson = remember(pendingDeletePersonId, persons) {
        pendingDeletePersonId?.let { id -> persons.firstOrNull { it.person.id == id }?.person }
    }

    var editingAccountHasTxs by remember { mutableStateOf(false) }
    LaunchedEffect(editingAccountId) {
        editingAccountHasTxs = editingAccountId?.let { onHasTransactionsForAccount(it) } ?: false
    }
    LaunchedEffect(pendingDeleteAccountId) {
        pendingDeleteAccountImpact = pendingDeleteAccountId?.let { onLoadAccountDeleteImpact(it) }
    }
    LaunchedEffect(pendingDeletePersonId) {
        pendingDeletePersonImpact = pendingDeletePersonId?.let { onLoadPersonDeleteImpact(it) }
    }

    val activeAccounts = remember(accounts) { accounts.filter { !it.isArchived } }
    val archivedAccounts = remember(accounts) { accounts.filter { it.isArchived } }
    val regularAccounts = remember(activeAccounts) { activeAccounts.filter { it.type == AccountType.REGULAR } }
    val savingsAccounts = remember(activeAccounts) { activeAccounts.filter { it.type == AccountType.SAVINGS } }
    val creditAccounts = remember(activeAccounts) { activeAccounts.filter { it.type == AccountType.CREDIT_CARD } }
    val debtAccounts = remember(activeAccounts) { activeAccounts.filter { it.type == AccountType.DEBT } }

    val privacyToggleHint = stringResource(R.string.toggle_privacy_hint)
    val privacyStateDesc = stringResource(if (privacyMode) R.string.privacy_hidden else R.string.privacy_visible)

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "hero_net_worth") {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = privacyToggleHint
                        stateDescription = privacyStateDesc
                    }
                    .clickable(role = Role.Switch) { onTogglePrivacy() }
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.net_worth),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                    Text(
                        text = MoneyMath.formatBidi(totalNetWorthBaseMinor, baseCurrency, privacyHidden = privacyMode, locale = locale),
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
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            perCurrencyTotals.forEach { (code, minor) ->
                                val curr = CurrencyCatalog.find(code, customCurrencies)
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                                ) {
                                    Text(
                                        text = "$code: ${MoneyMath.formatBidi(minor, curr, privacyHidden = privacyMode, locale = locale)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OutlinedButton(onClick = { showAddAccount = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.add_account), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = { showAddPerson = true }) {
                            Icon(Icons.Rounded.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.add_person), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (regularAccounts.isNotEmpty()) {
            item(key = "hdr_regular") { SectionHeader(stringResource(R.string.regular_accounts)) }
            items(regularAccounts, key = { it.id }) { acc ->
                AccountCard(
                    account = acc,
                    currency = CurrencyCatalog.find(acc.currencyCode, customCurrencies),
                    privacyMode = privacyMode,
                    onClick = { editingAccountId = acc.id },
                    onQuickTransfer = { onQuickTransferFrom(acc.id) }
                )
            }
        }

        if (savingsAccounts.isNotEmpty()) {
            item(key = "hdr_savings") { SectionHeader(stringResource(R.string.savings_goals)) }
            items(savingsAccounts, key = { it.id }) { acc ->
                AccountCard(
                    account = acc,
                    currency = CurrencyCatalog.find(acc.currencyCode, customCurrencies),
                    privacyMode = privacyMode,
                    onClick = { editingAccountId = acc.id },
                    onQuickTransfer = { onQuickTransferFrom(acc.id) }
                )
            }
        }

        if (creditAccounts.isNotEmpty()) {
            item(key = "hdr_credit") { SectionHeader(stringResource(R.string.credit_cards)) }
            items(creditAccounts, key = { it.id }) { acc ->
                AccountCard(
                    account = acc,
                    currency = CurrencyCatalog.find(acc.currencyCode, customCurrencies),
                    privacyMode = privacyMode,
                    onClick = { editingAccountId = acc.id },
                    onQuickTransfer = { onQuickTransferFrom(acc.id) }
                )
            }
        }

        if (debtAccounts.isNotEmpty() || persons.isNotEmpty()) {
            item(key = "hdr_debts") { SectionHeader(stringResource(R.string.debts_and_people)) }
            items(debtAccounts, key = { "debt_${it.id}" }) { acc ->
                AccountCard(
                    account = acc,
                    currency = CurrencyCatalog.find(acc.currencyCode, customCurrencies),
                    privacyMode = privacyMode,
                    onClick = { editingAccountId = acc.id },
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
                val entriesText = pluralStringResource(R.plurals.entries_count, p.entries.size, p.entries.size)
                val absNet = if (p.netBalanceMinor == Long.MIN_VALUE) Long.MAX_VALUE else abs(p.netBalanceMinor)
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
                            Text(
                                p.person.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "$statusLabel • $entriesText",
                                style = MaterialTheme.typography.bodySmall,
                                color = statusColor
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = MoneyMath.formatBidi(absNet, curr, privacyHidden = privacyMode, locale = locale),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = statusColor
                        )
                    }
                }
            }
        }

        if (archivedAccounts.isNotEmpty()) {
            item(key = "archived_toggle") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader("${stringResource(R.string.archived_accounts)} (${archivedAccounts.size})")
                    TextButton(onClick = { showArchived = !showArchived }) {
                        Text(stringResource(if (showArchived) R.string.hide_archived else R.string.show_archived))
                    }
                }
            }
            if (showArchived) {
                items(archivedAccounts, key = { "arch_${it.id}" }) { acc ->
                    AccountCard(
                        account = acc,
                        currency = CurrencyCatalog.find(acc.currencyCode, customCurrencies),
                        privacyMode = privacyMode,
                        onClick = { editingAccountId = acc.id },
                        onQuickTransfer = null
                    )
                }
            }
        }
    }

    if (showAddAccount) {
        AccountEditDialog(
            account = null,
            hasTransactions = false,
            defaultCurrency = baseCurrency.code,
            customCurrencies = customCurrencies,
            onSave = {
                onSaveAccount(it)
                showAddAccount = false
            },
            onArchive = null,
            onRequestDelete = null,
            onDismiss = { showAddAccount = false }
        )
    }

    editingAccount?.let { acc ->
        AccountEditDialog(
            account = acc,
            hasTransactions = editingAccountHasTxs,
            defaultCurrency = acc.currencyCode,
            customCurrencies = customCurrencies,
            onSave = {
                onSaveAccount(it)
                editingAccountId = null
            },
            onArchive = {
                onArchiveAccount(acc.id, !acc.isArchived)
                editingAccountId = null
            },
            onRequestDelete = {
                pendingDeleteAccountId = acc.id
            },
            onDismiss = { editingAccountId = null }
        )
    }

    pendingDeleteAccount?.let { acc ->
        val impact = pendingDeleteAccountImpact
        AlertDialog(
            onDismissRequest = { pendingDeleteAccountId = null },
            title = { Text(stringResource(R.string.confirm_delete_account_title)) },
            text = {
                val txCountText = pluralStringResource(
                    R.plurals.transactions_count,
                    impact?.transactionCount ?: 0,
                    impact?.transactionCount ?: 0
                )
                val ruleCountText = pluralStringResource(
                    R.plurals.rules_count,
                    impact?.recurringRuleCount ?: 0,
                    impact?.recurringRuleCount ?: 0
                )
                Text(
                    stringResource(
                        R.string.confirm_delete_account_message,
                        acc.name,
                        txCountText,
                        ruleCountText
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = acc.id
                    pendingDeleteAccountId = null
                    editingAccountId = null
                    onDeleteAccount(id)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAccountId = null }) { Text(stringResource(R.string.cancel)) }
            }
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
            },
            onRequestDeleteEntry = { entryId -> pendingDeleteEntryId = entryId },
            onRequestDeletePerson = { pendingDeletePersonId = personWithBalance.person.id },
            onDismiss = { activePersonId = null }
        )
    }

    pendingDeletePerson?.let { person ->
        AlertDialog(
            onDismissRequest = { pendingDeletePersonId = null },
            title = { Text(stringResource(R.string.confirm_delete_person_title)) },
            text = {
                val entriesText = pluralStringResource(
                    R.plurals.entries_count,
                    pendingDeletePersonImpact ?: 0,
                    pendingDeletePersonImpact ?: 0
                )
                Text(
                    stringResource(
                        R.string.confirm_delete_person_message,
                        person.name,
                        entriesText
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeletePersonId = null
                    activePersonId = null
                    onDeletePerson(person)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePersonId = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingDeleteEntryId?.let { entryId ->
        AlertDialog(
            onDismissRequest = { pendingDeleteEntryId = null },
            title = { Text(stringResource(R.string.confirm_delete_generic_title)) },
            text = { Text(stringResource(R.string.confirm_delete_generic_message, stringResource(R.string.debts_and_people))) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteEntryId = null
                    onDeletePersonEntry(entryId)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteEntryId = null }) { Text(stringResource(R.string.cancel)) }
            }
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
    onQuickTransfer: (() -> Unit)?
) {
    val locale = LocalConfiguration.current.locales[0]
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
                    Text(
                        account.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = buildList {
                        add(account.currencyCode)
                        if (account.excludeFromTotal) add(stringResource(R.string.excluded_badge))
                        if (account.type == AccountType.CREDIT_CARD && account.dueDayOfMonth != null) {
                            add(stringResource(R.string.due_day_badge, account.dueDayOfMonth))
                        }
                    }.joinToString(" • ")
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    text = MoneyMath.formatBidi(account.currentBalanceMinor, currency, privacyHidden = privacyMode, locale = locale),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (account.currentBalanceMinor < 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                if (onQuickTransfer != null) {
                    IconButton(onClick = onQuickTransfer) {
                        Icon(Icons.Rounded.SwapHoriz, contentDescription = stringResource(R.string.transfer))
                    }
                }
            }

            if (account.type == AccountType.SAVINGS && (account.targetAmountMinor ?: 0L) > 0L) {
                val target = account.targetAmountMinor!!
                val fraction = (account.currentBalanceMinor.toDouble() / target.toDouble()).coerceIn(0.0, 1.0).toFloat()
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
                    Text("${(fraction * 100f).toInt()}%", style = MaterialTheme.typography.labelSmall)
                    Text(
                        "${stringResource(R.string.target_goal)}: ${MoneyMath.formatBidi(target, currency, privacyHidden = privacyMode, locale = locale)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (account.type == AccountType.CREDIT_CARD && (account.creditLimitMinor ?: 0L) > 0L) {
                val limit = account.creditLimitMinor!!
                val used = if (account.currentBalanceMinor == Long.MIN_VALUE) Long.MAX_VALUE else (-account.currentBalanceMinor).coerceAtLeast(0L)
                val fraction = (used.toDouble() / limit.toDouble()).coerceIn(0.0, 1.0).toFloat()
                LinearProgressIndicator(
                    progress = { fraction },
                    color = if (fraction > 0.8f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Text(
                    "${stringResource(R.string.credit_limit)}: ${MoneyMath.formatBidi(limit, currency, privacyHidden = privacyMode, locale = locale)}",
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
    hasTransactions: Boolean,
    defaultCurrency: String,
    customCurrencies: List<CurrencyInfo>,
    onSave: (AccountEntity) -> Unit,
    onArchive: (() -> Unit)?,
    onRequestDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val formKey = account?.id ?: -1L
    var name by rememberSaveable(formKey) { mutableStateOf(account?.name ?: "") }
    var typeName by rememberSaveable(formKey) { mutableStateOf((account?.type ?: AccountType.REGULAR).name) }
    val type = remember(typeName) {
        AccountType.entries.firstOrNull { it.name == typeName } ?: AccountType.REGULAR
    }
    var currencyCode by rememberSaveable(formKey) { mutableStateOf(account?.currencyCode ?: defaultCurrency) }
    val currInfo = CurrencyCatalog.find(currencyCode, customCurrencies)
    var initialText by rememberSaveable(formKey) {
        mutableStateOf(
            if (account != null) MoneyMath.formatPlainMajor(account.initialBalanceMinor, currInfo.decimals) else "0"
        )
    }
    var targetText by rememberSaveable(formKey) {
        mutableStateOf(account?.targetAmountMinor?.let { MoneyMath.formatPlainMajor(it, currInfo.decimals) } ?: "")
    }
    var creditLimitText by rememberSaveable(formKey) {
        mutableStateOf(account?.creditLimitMinor?.let { MoneyMath.formatPlainMajor(it, currInfo.decimals) } ?: "")
    }
    var dueDayText by rememberSaveable(formKey) { mutableStateOf(account?.dueDayOfMonth?.toString() ?: "") }
    var excludeFromTotal by rememberSaveable(formKey) { mutableStateOf(account?.excludeFromTotal ?: false) }
    var iconKey by rememberSaveable(formKey) { mutableStateOf(account?.iconKey ?: "wallet") }
    var colorHex by rememberSaveable(formKey) { mutableLongStateOf(account?.colorHex ?: 0xFF0E6B58L) }
    var showCurrencyPicker by rememberSaveable { mutableStateOf(false) }

    var nameError by remember { mutableStateOf<String?>(null) }
    var initialError by remember { mutableStateOf<String?>(null) }
    var targetError by remember { mutableStateOf<String?>(null) }
    var limitError by remember { mutableStateOf<String?>(null) }
    var dueDayError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val errRequired = stringResource(R.string.error_required_field)
    val errNumber = stringResource(R.string.error_invalid_number)
    val errDueDay = stringResource(R.string.error_invalid_due_day)
    val currencyLocked = account != null && hasTransactions

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(if (account == null) R.string.add_account else R.string.edit_account),
                    modifier = Modifier.weight(1f)
                )
                Row {
                    if (onArchive != null) {
                        val isArch = account?.isArchived == true
                        IconButton(onClick = onArchive) {
                            Icon(
                                if (isArch) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                                contentDescription = stringResource(
                                    if (isArch) R.string.unarchive_account else R.string.archive_account
                                )
                            )
                        }
                    }
                    if (onRequestDelete != null) {
                        IconButton(onClick = onRequestDelete) {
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
                            onClick = { typeName = t.name },
                            label = { Text(stringResource(res)) }
                        )
                    }
                }
                OutlinedButton(
                    onClick = { showCurrencyPicker = true },
                    enabled = !currencyLocked,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("${stringResource(R.string.currency)}: ${currInfo.code} (${currInfo.symbol})")
                }
                if (currencyLocked) {
                    Text(
                        text = stringResource(R.string.currency_locked_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(
                    value = initialText,
                    onValueChange = {
                        initialText = it
                        initialError = null
                    },
                    label = { Text(stringResource(R.string.initial_balance)) },
                    isError = initialError != null,
                    supportingText = initialError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (type == AccountType.SAVINGS) {
                    OutlinedTextField(
                        value = targetText,
                        onValueChange = {
                            targetText = it
                            targetError = null
                        },
                        label = { Text(stringResource(R.string.target_goal)) },
                        isError = targetError != null,
                        supportingText = targetError?.let { msg -> { Text(msg) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (type == AccountType.CREDIT_CARD) {
                    OutlinedTextField(
                        value = creditLimitText,
                        onValueChange = {
                            creditLimitText = it
                            limitError = null
                        },
                        label = { Text(stringResource(R.string.credit_limit)) },
                        isError = limitError != null,
                        supportingText = limitError?.let { msg -> { Text(msg) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = dueDayText,
                        onValueChange = {
                            dueDayText = it.filter { ch -> ch in '0'..'9' }.take(2)
                            dueDayError = null
                        },
                        label = { Text(stringResource(R.string.due_day_of_month)) },
                        isError = dueDayError != null,
                        supportingText = dueDayError?.let { msg -> { Text(msg) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.exclude_from_total),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = excludeFromTotal, onCheckedChange = { excludeFromTotal = it })
                }
                Text(stringResource(R.string.color), style = MaterialTheme.typography.labelMedium)
                ColorPickerGrid(selectedColorHex = colorHex, onSelect = { colorHex = it })
                Text(stringResource(R.string.icon), style = MaterialTheme.typography.labelMedium)
                IconPickerGrid(selectedIconKey = iconKey, accentColor = Color(colorHex), onSelect = { iconKey = it })
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSaving,
                onClick = {
                    if (isSaving) return@TextButton
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        nameError = errRequired
                        return@TextButton
                    }
                    val initMinor = if (initialText.isBlank()) {
                        0L
                    } else {
                        MoneyMath.parseToMinorUnits(initialText, currInfo.decimals)
                    }
                    if (initMinor == null) {
                        initialError = errNumber
                        return@TextButton
                    }
                    val targetMinor = if (type == AccountType.SAVINGS && targetText.isNotBlank()) {
                        MoneyMath.parseToMinorUnits(targetText, currInfo.decimals).also {
                            if (it == null || it < 0L) {
                                targetError = errNumber
                                return@TextButton
                            }
                        }
                    } else null
                    val limitMinor = if (type == AccountType.CREDIT_CARD && creditLimitText.isNotBlank()) {
                        MoneyMath.parseToMinorUnits(creditLimitText, currInfo.decimals).also {
                            if (it == null || it < 0L) {
                                limitError = errNumber
                                return@TextButton
                            }
                        }
                    } else null
                    val dueDay = if (type == AccountType.CREDIT_CARD && dueDayText.isNotBlank()) {
                        val parsed = dueDayText.toIntOrNull()
                        if (parsed == null || parsed !in 1..31) {
                            dueDayError = errDueDay
                            return@TextButton
                        }
                        parsed
                    } else null
                    isSaving = true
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
                }
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )

    if (showCurrencyPicker && !currencyLocked) {
        CurrencyPickerDialog(
            currencies = CurrencyCatalog.all(customCurrencies),
            selectedCode = currencyCode,
            onSelect = {
                currencyCode = it.code
                initialError = null
                targetError = null
                limitError = null
            },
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
    var name by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var currencyCode by rememberSaveable { mutableStateOf(defaultCurrency) }
    var showCurrencyPicker by rememberSaveable { mutableStateOf(false) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    val errRequired = stringResource(R.string.error_required_field)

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
            TextButton(
                enabled = !isSaving,
                onClick = {
                    if (isSaving) return@TextButton
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        nameError = errRequired
                        return@TextButton
                    }
                    isSaving = true
                    onSave(PersonEntity(name = trimmed, note = note.trim(), currencyCode = currencyCode))
                }
            ) { Text(stringResource(R.string.save)) }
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
    onRecordEntry: suspend (DebtDirection, Long, String, Boolean, Long?) -> Result<Unit>,
    onRequestDeleteEntry: (Long) -> Unit,
    onRequestDeletePerson: () -> Unit,
    onDismiss: () -> Unit
) {
    val formKey = personWithBalance.person.id
    val defaultAccId = remember(accounts, currency.code) {
        accounts.firstOrNull { it.currencyCode.equals(currency.code, ignoreCase = true) }?.id
            ?: accounts.firstOrNull()?.id
    }
    var directionName by rememberSaveable(formKey) { mutableStateOf(DebtDirection.THEY_OWE.name) }
    val direction = if (directionName == DebtDirection.I_OWE.name) DebtDirection.I_OWE else DebtDirection.THEY_OWE
    var amountText by rememberSaveable(formKey) { mutableStateOf("") }
    var note by rememberSaveable(formKey) { mutableStateOf("") }
    var moveMoney by rememberSaveable(formKey) { mutableStateOf(accounts.isNotEmpty()) }
    var selectedAccountId by rememberSaveable(formKey) { mutableStateOf(defaultAccId) }
    var entryError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val errInvalidAmount = stringResource(R.string.error_invalid_amount)
    val errNoAccount = stringResource(R.string.error_no_account)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(personWithBalance.person.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = onRequestDeletePerson) {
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
                        onClick = { directionName = DebtDirection.THEY_OWE.name },
                        label = { Text(stringResource(R.string.debt_lent)) }
                    )
                    FilterChip(
                        selected = direction == DebtDirection.I_OWE,
                        onClick = { directionName = DebtDirection.I_OWE.name },
                        label = { Text(stringResource(R.string.debt_borrowed)) }
                    )
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = {
                        amountText = it
                        entryError = null
                    },
                    label = { Text("${stringResource(R.string.amount)} (${currency.code})") },
                    isError = entryError != null,
                    supportingText = entryError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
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
                    Switch(checked = moveMoney, onCheckedChange = {
                        moveMoney = it
                        entryError = null
                    })
                }
                if (moveMoney && accounts.isEmpty()) {
                    Text(
                        text = errNoAccount,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (moveMoney && accounts.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.forEach { acc ->
                            FilterChip(
                                selected = selectedAccountId == acc.id,
                                onClick = {
                                    selectedAccountId = acc.id
                                    entryError = null
                                },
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
                                    text = "${if (entry.direction == DebtDirection.THEY_OWE) "+" else "-"}${MoneyMath.formatBidi(entry.amountMinor, currency, privacyHidden = privacyMode, locale = locale)}",
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (entry.note.isNotBlank()) {
                                    Text(entry.note, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            IconButton(onClick = { onRequestDeleteEntry(entry.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSaving,
                onClick = {
                    if (isSaving) return@TextButton
                    val minor = MoneyMath.parseToMinorUnits(amountText, currency.decimals)
                    if (minor == null || minor <= 0L) {
                        entryError = errInvalidAmount
                        return@TextButton
                    }
                    if (moveMoney && (accounts.isEmpty() || selectedAccountId == null)) {
                        entryError = errNoAccount
                        return@TextButton
                    }
                    isSaving = true
                    scope.launch {
                        val res = onRecordEntry(direction, minor, note.trim(), moveMoney, selectedAccountId)
                        isSaving = false
                        if (res.isSuccess) {
                            onDismiss()
                        } else {
                            entryError = res.exceptionOrNull()?.message ?: errInvalidAmount
                        }
                    }
                }
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}
