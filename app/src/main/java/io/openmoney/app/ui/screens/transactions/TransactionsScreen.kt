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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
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
import java.math.BigInteger
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields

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
    val locale = LocalConfiguration.current.locales[0]
    var showCalendarMode by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterAccountId by rememberSaveable { mutableStateOf<Long?>(null) }
    var filterTypeName by rememberSaveable { mutableStateOf<String?>(null) }
    val filterType = remember(filterTypeName) {
        filterTypeName?.let { name -> TransactionType.entries.firstOrNull { it.name == name } }
    }
    var filterTagId by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedCalendarDateIso by rememberSaveable(period.type, period.startDate.toString(), period.endDate.toString()) {
        mutableStateOf<String?>(null)
    }
    val selectedCalendarDate = remember(selectedCalendarDateIso) {
        selectedCalendarDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    }
    // Synchronously lock pending recurring rule buttons after a tap until the rule leaves pending state
    val busyRuleIds = remember { mutableStateMapOf<Long, Boolean>() }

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

    // Derive a valid calendar month even for ALL (never show January 1970!), YEAR, or custom payday cycles
    val calendarMonth = remember(period, periodTxs) {
        when (period.type) {
            PeriodType.ALL -> {
                val latestDate = periodTxs.maxOfOrNull { PeriodCalculator.epochMillisToLocalDate(it.transaction.timestamp) }
                    ?: LocalDate.now()
                YearMonth.from(latestDate)
            }
            PeriodType.YEAR -> {
                val today = LocalDate.now()
                if (today.year == period.startDate.year) YearMonth.from(today)
                else YearMonth.of(period.startDate.year, 1)
            }
            else -> {
                val today = LocalDate.now()
                if (!today.isBefore(period.startDate) && !today.isAfter(period.endDate)) YearMonth.from(today)
                else YearMonth.from(period.endDate)
            }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "period_bar") {
            PeriodSelectorBar(
                period = period,
                onPrevious = onPreviousPeriod,
                onNext = onNextPeriod,
                onSelectType = onSelectPeriodType
            )
        }

        item(key = "search_and_mode") {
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

        item(key = "filter_chips") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item(key = "f_all") {
                    FilterChip(
                        selected = filterType == null && filterAccountId == null && filterTagId == null,
                        onClick = {
                            filterTypeName = null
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
                    item(key = "f_type_${type.name}") {
                        FilterChip(
                            selected = filterType == type,
                            onClick = { filterTypeName = if (filterType == type) null else type.name },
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

        if (pendingRules.isNotEmpty()) {
            item(key = "pending_rules") {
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
                            val isRuleBusy = busyRuleIds[rule.id] == true
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        rule.title,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        MoneyMath.formatBidi(rule.amountMinor, curr, privacyHidden = privacyMode, locale = locale),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Row {
                                    TextButton(
                                        enabled = !isRuleBusy,
                                        onClick = {
                                            if (!isRuleBusy) {
                                                busyRuleIds[rule.id] = true
                                                onSkipRecurring(rule.id)
                                            }
                                        }
                                    ) {
                                        Text(stringResource(R.string.skip))
                                    }
                                    TextButton(
                                        enabled = !isRuleBusy,
                                        onClick = {
                                            if (!isRuleBusy) {
                                                busyRuleIds[rule.id] = true
                                                onConfirmRecurring(rule.id)
                                            }
                                        }
                                    ) {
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

        if (showCalendarMode) {
            item(key = "calendar_grid") {
                TransactionCalendarGrid(
                    yearMonth = calendarMonth,
                    transactions = periodTxs,
                    recurringRules = recurringRules.filter { it.isActive },
                    selectedDate = selectedCalendarDate,
                    onSelectDate = { d ->
                        selectedCalendarDateIso = if (selectedCalendarDate == d) null else d.toString()
                    }
                )
            }
        }

        if (groupedByDate.isEmpty()) {
            item(key = "empty_state") {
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
    val locale = LocalConfiguration.current.locales[0]
    val firstDayOfWeek = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    val orderedDays = remember(firstDayOfWeek) {
        (0..6).map { offset -> firstDayOfWeek.plus(offset.toLong()) }
    }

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
    val leadingBlanks = (firstOfMonth.dayOfWeek.value - firstDayOfWeek.value + 7) % 7
    val daysInMonth = yearMonth.lengthOfMonth()
    val totalCells = leadingBlanks + daysInMonth
    val rows = (totalCells + 6) / 7
    val monthHeader = remember(yearMonth, locale) {
        yearMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = monthHeader,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                orderedDays.forEach { dow ->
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
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val label = when (date) {
        today -> stringResource(R.string.today)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        else -> date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", locale))
    }
    val cashFlowTxs = transactions.filter {
        it.transaction.type == TransactionType.INCOME || it.transaction.type == TransactionType.EXPENSE
    }
    val distinctCurrencies = cashFlowTxs.map { it.transaction.currencyCode.uppercase() }.distinct()
    val (displayCurrency, dayNet) = if (distinctCurrencies.size == 1) {
        val singleCurr = CurrencyCatalog.find(distinctCurrencies.first(), customCurrencies)
        var rawSum = BigInteger.ZERO
        for (item in cashFlowTxs) {
            val amt = BigInteger.valueOf(item.transaction.amountMinor)
            rawSum = if (item.transaction.type == TransactionType.INCOME) rawSum.add(amt) else rawSum.subtract(amt)
        }
        val clamped = rawSum.coerceIn(BigInteger.valueOf(Long.MIN_VALUE), BigInteger.valueOf(Long.MAX_VALUE)).toLong()
        singleCurr to clamped
    } else {
        var baseSum = BigInteger.ZERO
        for (item in cashFlowTxs) {
            val src = CurrencyCatalog.find(item.transaction.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(src.code, baseCurrency.code, exchangeRates, baseCurrency.code)
                ?: continue
            val converted = MoneyMath.convertOrNull(item.transaction.amountMinor, src.decimals, baseCurrency.decimals, rate)
                ?: continue
            val amt = BigInteger.valueOf(converted)
            baseSum = if (item.transaction.type == TransactionType.INCOME) baseSum.add(amt) else baseSum.subtract(amt)
        }
        val clamped = baseSum.coerceIn(BigInteger.valueOf(Long.MIN_VALUE), BigInteger.valueOf(Long.MAX_VALUE)).toLong()
        baseCurrency to clamped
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (dayNet != 0L) {
            Text(
                text = MoneyMath.formatBidi(dayNet, displayCurrency, showSign = true, privacyHidden = privacyMode, locale = locale),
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
    val locale = LocalConfiguration.current.locales[0]
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val tx = item.transaction
    val curr = CurrencyCatalog.find(tx.currencyCode, customCurrencies)

    val title = when {
        tx.isSplit -> stringResource(R.string.split_transaction)
        tx.type == TransactionType.TRANSFER -> {
            val arrow = if (isRtl) "←" else "→"
            "${item.account?.name ?: "?"} $arrow ${item.toAccount?.name ?: "?"}"
        }
        tx.type == TransactionType.ADJUSTMENT -> stringResource(R.string.adjustment)
        tx.type == TransactionType.DEBT_OUT -> stringResource(R.string.debt_lent)
        tx.type == TransactionType.DEBT_IN -> stringResource(R.string.debt_borrowed)
        else -> item.category?.name ?: stringResource(R.string.uncategorized)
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
        TransactionType.EXPENSE, TransactionType.DEBT_OUT -> MoneyMath.safeNegate(tx.amountMinor)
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
                    Text(
                        title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (tx.receiptPath != null) {
                        Icon(
                            Icons.Rounded.AttachFile,
                            contentDescription = stringResource(R.string.receipt_photo),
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
                text = MoneyMath.formatBidi(
                    minorUnits = signedMinor,
                    currency = curr,
                    showSign = tx.type == TransactionType.INCOME || tx.type == TransactionType.ADJUSTMENT,
                    privacyHidden = privacyMode,
                    locale = locale
                ),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = amountColor
            )
        }
    }
}
