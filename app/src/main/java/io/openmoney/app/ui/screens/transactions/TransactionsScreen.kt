package io.openmoney.app.ui.screens.transactions

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.DatePeriod
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.TagEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.TransactionWithDetails
import io.openmoney.app.ui.components.PeriodSelectorBar
import io.openmoney.app.ui.theme.IconsCatalog
import io.openmoney.app.ui.theme.LocalFinanceColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(
    period: DatePeriod,
    transactions: List<TransactionWithDetails>,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    tags: List<TagEntity>,
    recurringRules: List<RecurringRuleEntity>,
    customCurrencies: List<CurrencyInfo>,
    exchangeRates: Map<Pair<String, String>, java.math.BigDecimal> = emptyMap(),
    baseCurrency: CurrencyInfo,
    privacyMode: Boolean,
    onPreviousPeriod: () -> Unit,
    onNextPeriod: () -> Unit,
    onSelectPeriodType: (PeriodType) -> Unit,
    onEditTransaction: (TransactionWithDetails) -> Unit,
    onConfirmRecurring: (Long) -> Unit,
    onSkipRecurring: (Long) -> Unit
) {
    val financeColors = LocalFinanceColors.current
    var showCalendarMode by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var filterAccountId by remember { mutableStateOf<Long?>(null) }
    var filterType by remember { mutableStateOf<TransactionType?>(null) }
    var filterTagId by remember { mutableStateOf<Long?>(null) }
    var selectedCalendarDate by remember(period) { mutableStateOf<LocalDate?>(null) }

    val catById = remember(categories) { categories.associateBy { it.id } }
    val startMillis = period.startEpochMillis()
    val endMillis = period.endEpochMillisExclusive()

    val periodTxs = remember(transactions, catById, startMillis, endMillis, searchQuery, filterAccountId, filterType, filterTagId) {
        val q = searchQuery.trim().lowercase()
        transactions.filter { item ->
            val tx = item.transaction
            if (tx.timestamp < startMillis || tx.timestamp >= endMillis) return@filter false
            if (filterAccountId != null && tx.accountId != filterAccountId && tx.toAccountId != filterAccountId) return@filter false
            if (filterType != null && tx.type != filterType) return@filter false
            if (filterTagId != null && item.tags.none { it.id == filterTagId }) return@filter false
            if (q.isNotEmpty()) {
                val matchesNote = tx.note.lowercase().contains(q)
                val matchesCat = item.category?.name?.lowercase()?.contains(q) == true
                val matchesSub = item.subcategory?.name?.lowercase()?.contains(q) == true
                val matchesAcc = item.account?.name?.lowercase()?.contains(q) == true
                val matchesToAcc = item.toAccount?.name?.lowercase()?.contains(q) == true
                val matchesSplit = item.splitItems.any { s ->
                    catById[s.categoryId]?.name?.lowercase()?.contains(q) == true ||
                        s.subcategoryId?.let { catById[it]?.name?.lowercase()?.contains(q) } == true ||
                        s.note.lowercase().contains(q)
                }
                val matchesTag = item.tags.any { it.name.lowercase().contains(q) }
                if (!matchesNote && !matchesCat && !matchesSub && !matchesAcc && !matchesToAcc && !matchesSplit && !matchesTag) {
                    return@filter false
                }
            }
            true
        }
    }

    val pendingRules = remember(recurringRules) {
        recurringRules.filter { it.isActive && it.pendingConfirmation }
    }

    val displayedTxs = remember(periodTxs, showCalendarMode, selectedCalendarDate) {
        if (showCalendarMode && selectedCalendarDate != null) {
            periodTxs.filter { PeriodCalculator.epochMillisToLocalDate(it.transaction.timestamp) == selectedCalendarDate }
        } else {
            periodTxs
        }
    }

    val groupedByDate = remember(displayedTxs) {
        displayedTxs.groupBy { PeriodCalculator.epochMillisToLocalDate(it.transaction.timestamp) }
            .toSortedMap(compareByDescending { it })
    }

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            PeriodSelectorBar(
                period = period,
                onPrevious = onPreviousPeriod,
                onNext = onNextPeriod,
                onSelectType = onSelectPeriodType
            )
        }

        // List / Calendar toggle + Search
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.search_transactions), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.clear))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(
                        selected = !showCalendarMode,
                        onClick = { showCalendarMode = false },
                        shape = SegmentedButtonDefaults.itemShape(0, 2)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.FormatListBulleted, contentDescription = stringResource(R.string.list_view), modifier = Modifier.size(18.dp))
                    }
                    SegmentedButton(
                        selected = showCalendarMode,
                        onClick = { showCalendarMode = true },
                        shape = SegmentedButtonDefaults.itemShape(1, 2)
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = stringResource(R.string.calendar_view), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Quick Filter Chips (Type, Account, Tag)
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    FilterChip(
                        selected = filterType == null && filterAccountId == null && filterTagId == null,
                        onClick = {
                            filterType = null
                            filterAccountId = null
                            filterTagId = null
                        },
                        label = { Text(stringResource(R.string.all)) }
                    )
                }
                listOf(
                    TransactionType.EXPENSE to R.string.expense,
                    TransactionType.INCOME to R.string.income,
                    TransactionType.TRANSFER to R.string.transfer
                ).forEach { (type, res) ->
                    item {
                        FilterChip(
                            selected = filterType == type,
                            onClick = { filterType = if (filterType == type) null else type },
                            label = { Text(stringResource(res)) }
                        )
                    }
                }
                items(accounts.filter { !it.isArchived }, key = { "f_acc_${it.id}" }) { acc ->
                    FilterChip(
                        selected = filterAccountId == acc.id,
                        onClick = { filterAccountId = if (filterAccountId == acc.id) null else acc.id },
                        label = { Text(acc.name) }
                    )
                }
                items(tags, key = { "f_tag_${it.id}" }) { tag ->
                    FilterChip(
                        selected = filterTagId == tag.id,
                        onClick = { filterTagId = if (filterTagId == tag.id) null else tag.id },
                        label = { Text("#${tag.name}") }
                    )
                }
            }
        }

        // Pending recurring transaction confirmations banner
        if (pendingRules.isNotEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(
                                text = stringResource(R.string.pending_confirmations),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        pendingRules.forEach { rule ->
                            val curr = CurrencyCatalog.find(rule.currencyCode, customCurrencies)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(rule.title, fontWeight = FontWeight.Medium)
                                    Text(
                                        MoneyMath.format(rule.amountMinor, curr, privacyHidden = privacyMode),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Row {
                                    TextButton(onClick = { onSkipRecurring(rule.id) }) {
                                        Text(stringResource(R.string.skip))
                                    }
                                    TextButton(onClick = { onConfirmRecurring(rule.id) }) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text(stringResource(R.string.confirm_now))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Toggleable Monthly Calendar Grid (XPENC & Minus feature!)
        if (showCalendarMode) {
            item {
                val month = YearMonth.from(period.startDate)
                TransactionCalendarGrid(
                    yearMonth = month,
                    transactions = periodTxs,
                    recurringRules = recurringRules.filter { it.isActive },
                    selectedDate = selectedCalendarDate,
                    onSelectDate = { d ->
                        selectedCalendarDate = if (selectedCalendarDate == d) null else d
                    }
                )
            }
        }

        // Empty state
        if (groupedByDate.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.no_transactions),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            groupedByDate.forEach { (date, dayTxs) ->
                item(key = "header_$date") {
                    DayHeaderRow(
                        date = date,
                        transactions = dayTxs,
                        customCurrencies = customCurrencies,
                        exchangeRates = exchangeRates,
                        baseCurrency = baseCurrency,
                        privacyMode = privacyMode
                    )
                }
                items(dayTxs, key = { it.transaction.id }) { item ->
                    TransactionRowCard(
                        item = item,
                        customCurrencies = customCurrencies,
                        privacyMode = privacyMode,
                        onClick = { onEditTransaction(item) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TransactionCalendarGrid(
    yearMonth: YearMonth,
    transactions: List<TransactionWithDetails>,
    recurringRules: List<RecurringRuleEntity>,
    selectedDate: LocalDate?,
    onSelectDate: (LocalDate) -> Unit
) {
    val financeColors = LocalFinanceColors.current
    val txByDate = remember(transactions) {
        transactions.groupBy { PeriodCalculator.epochMillisToLocalDate(it.transaction.timestamp) }
    }
    val dueDates = remember(recurringRules, yearMonth) {
        recurringRules
            .map { PeriodCalculator.epochMillisToLocalDate(it.nextDueMillis) }
            .filter { YearMonth.from(it) == yearMonth }
            .toSet()
    }

    val firstOfMonth = yearMonth.atDay(1)
    val leadingBlanks = (firstOfMonth.dayOfWeek.value - 1) // Monday = 0
    val daysInMonth = yearMonth.lengthOfMonth()
    val totalCells = leadingBlanks + daysInMonth
    val rows = (totalCells + 6) / 7
    val locale = Locale.getDefault()

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth()) {
                DayOfWeek.entries.forEach { dow ->
                    val dayHeader = if (locale.language == "ar") {
                        dow.getDisplayName(TextStyle.NARROW_STANDALONE, locale)
                    } else {
                        dow.getDisplayName(TextStyle.SHORT, locale).take(2)
                    }
                    Text(
                        text = dayHeader,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            for (r in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (c in 0 until 7) {
                        val cellIndex = r * 7 + c
                        val dayNum = cellIndex - leadingBlanks + 1
                        if (dayNum in 1..daysInMonth) {
                            val date = yearMonth.atDay(dayNum)
                            val dayList = txByDate[date].orEmpty()
                            val hasExp = dayList.any { it.transaction.type == TransactionType.EXPENSE }
                            val hasInc = dayList.any { it.transaction.type == TransactionType.INCOME }
                            val hasUpcoming = date in dueDates
                            val isSelected = selectedDate == date
                            val isToday = date == LocalDate.now()

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        when {
                                            isSelected -> MaterialTheme.colorScheme.primaryContainer
                                            isToday -> MaterialTheme.colorScheme.surfaceContainerHighest
                                            else -> Color.Transparent
                                        }
                                    )
                                    .then(
                                        if (isToday) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                                        else Modifier
                                    )
                                    .clickable { onSelectDate(date) },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = dayNum.toString(),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        if (hasInc) {
                                            Box(Modifier.size(5.dp).clip(CircleShape).background(financeColors.income))
                                        }
                                        if (hasExp) {
                                            Box(Modifier.size(5.dp).clip(CircleShape).background(financeColors.expense))
                                        }
                                        if (hasUpcoming) {
                                            Box(Modifier.size(5.dp).clip(CircleShape).background(financeColors.warning))
                                        }
                                    }
                                }
                            }
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayHeaderRow(
    date: LocalDate,
    transactions: List<TransactionWithDetails>,
    customCurrencies: List<CurrencyInfo>,
    exchangeRates: Map<Pair<String, String>, java.math.BigDecimal>,
    baseCurrency: CurrencyInfo,
    privacyMode: Boolean
) {
    val today = LocalDate.now()
    val label = when (date) {
        today -> stringResource(R.string.today)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        else -> date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy"))
    }
    val cashFlowTxs = transactions.filter {
        it.transaction.type == TransactionType.INCOME || it.transaction.type == TransactionType.EXPENSE
    }
    val distinctCurrencies = cashFlowTxs.map { it.transaction.currencyCode.uppercase() }.distinct()
    val (displayCurrency, dayNet) = if (distinctCurrencies.size == 1) {
        val singleCurr = CurrencyCatalog.find(distinctCurrencies.first(), customCurrencies)
        val rawSum = cashFlowTxs.sumOf {
            if (it.transaction.type == TransactionType.INCOME) it.transaction.amountMinor else -it.transaction.amountMinor
        }
        singleCurr to rawSum
    } else {
        var baseSum = 0L
        for (item in cashFlowTxs) {
            val src = CurrencyCatalog.find(item.transaction.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(src.code, baseCurrency.code, exchangeRates, baseCurrency.code)
                ?: continue
            val converted = MoneyMath.convert(item.transaction.amountMinor, src.decimals, baseCurrency.decimals, rate)
            baseSum += if (item.transaction.type == TransactionType.INCOME) converted else -converted
        }
        baseCurrency to baseSum
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (dayNet != 0L) {
            Text(
                text = MoneyMath.format(dayNet, displayCurrency, showSign = true, privacyHidden = privacyMode),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TransactionRowCard(
    item: TransactionWithDetails,
    customCurrencies: List<CurrencyInfo>,
    privacyMode: Boolean,
    onClick: () -> Unit
) {
    val financeColors = LocalFinanceColors.current
    val tx = item.transaction
    val curr = CurrencyCatalog.find(tx.currencyCode, customCurrencies)

    val title = when {
        tx.isSplit -> stringResource(R.string.split_transaction)
        tx.type == TransactionType.TRANSFER ->
            "${item.account?.name ?: "?"} → ${item.toAccount?.name ?: "?"}"
        tx.type == TransactionType.ADJUSTMENT -> stringResource(R.string.adjustment)
        tx.type == TransactionType.DEBT_OUT -> stringResource(R.string.debt_lent)
        tx.type == TransactionType.DEBT_IN -> stringResource(R.string.debt_borrowed)
        else -> item.category?.name ?: stringResource(R.string.expense)
    }

    val subtitleParts = buildList {
        item.subcategory?.name?.let { add(it) }
        if (tx.type != TransactionType.TRANSFER) {
            item.account?.name?.let { add(it) }
        }
        if (tx.note.isNotBlank()) add(tx.note)
        if (item.tags.isNotEmpty()) add(item.tags.joinToString(" ") { "#${it.name}" })
    }

    val iconBg = when {
        item.category != null -> Color(item.category.colorHex)
        tx.type == TransactionType.TRANSFER -> financeColors.transfer
        tx.type == TransactionType.DEBT_OUT || tx.type == TransactionType.DEBT_IN -> financeColors.debtPositive
        else -> MaterialTheme.colorScheme.primary
    }

    val amountColor = when (tx.type) {
        TransactionType.INCOME -> financeColors.income
        TransactionType.EXPENSE -> financeColors.expense
        TransactionType.TRANSFER -> financeColors.transfer
        else -> MaterialTheme.colorScheme.onSurface
    }

    val signedMinor = when (tx.type) {
        TransactionType.EXPENSE, TransactionType.DEBT_OUT -> -tx.amountMinor
        TransactionType.INCOME, TransactionType.DEBT_IN -> tx.amountMinor
        else -> tx.amountMinor
    }

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                val vector = when {
                    tx.isSplit -> Icons.AutoMirrored.Rounded.CallSplit
                    tx.type == TransactionType.TRANSFER -> Icons.Rounded.SwapHoriz
                    item.category != null -> IconsCatalog.resolve(item.category.iconKey)
                    else -> IconsCatalog.resolve("wallet")
                }
                Icon(vector, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (tx.receiptPath != null) {
                        Icon(
                            Icons.Rounded.AttachFile,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (subtitleParts.isNotEmpty()) {
                    Text(
                        text = subtitleParts.joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = MoneyMath.format(
                    minorUnits = signedMinor,
                    currency = curr,
                    showSign = tx.type == TransactionType.INCOME || tx.type == TransactionType.ADJUSTMENT,
                    privacyHidden = privacyMode
                ),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = amountColor
            )
        }
    }
}
