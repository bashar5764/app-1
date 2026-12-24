package io.openmoney.app.widget

import android.content.Context
import android.content.Intent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import io.openmoney.app.MainActivity
import io.openmoney.app.OpenMoneyApp
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import kotlinx.coroutines.flow.first

class BalanceSummaryWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? OpenMoneyApp ?: return
        val container = app.container
        val prefs = container.preferences.preferencesFlow.first()
        val accounts = container.financeRepository.observeActiveAccounts().first()
        val txs = container.financeRepository.observeAllTransactionsWithDetails().first()
        val rates = container.financeRepository.observeExchangeRatesMap().first()
        val customCurrencies = container.financeRepository.observeCustomCurrencies().first()
        val baseCurr = CurrencyCatalog.find(prefs.baseCurrency, customCurrencies)

        val netWorth = container.financeRepository.computeTotalNetWorthBaseMinor(
            accounts, prefs.baseCurrency, rates, customCurrencies
        )
        val monthPeriod = PeriodCalculator.currentPeriod(PeriodType.MONTH, monthStartDay = prefs.monthStartDay)
        val (income, expense) = container.financeRepository.computeCashFlowTotals(
            txs, monthPeriod, prefs.baseCurrency, rates, customCurrencies
        )

        val netWorthStr = MoneyMath.format(netWorth, baseCurr, privacyHidden = prefs.privacyMode)
        val incomeDisplay = if (prefs.privacyMode) "••••" else "+${MoneyMath.format(income, baseCurr)}"
        val expenseDisplay = if (prefs.privacyMode) "••••" else "-${MoneyMath.format(expense, baseCurr)}"

        val openAppIntent = Intent(context, MainActivity::class.java)
        val addExpenseIntent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_QUICK_EXPENSE
        }
        val addIncomeIntent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_QUICK_INCOME
        }

        provideContent {
            GlanceTheme {
                Column(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(GlanceTheme.colors.surface)
                        .cornerRadius(20.dp)
                        .padding(14.dp)
                        .clickable(actionStartActivity(openAppIntent))
                ) {
                    Text(
                        text = "OpenMoney",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    )
                    Text(
                        text = netWorthStr,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Spacer(GlanceModifier.height(6.dp))
                    Row(modifier = GlanceModifier.fillMaxWidth()) {
                        Text(
                            text = incomeDisplay,
                            style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 12.sp)
                        )
                        Spacer(GlanceModifier.width(12.dp))
                        Text(
                            text = expenseDisplay,
                            style = TextStyle(color = GlanceTheme.colors.error, fontSize = 12.sp)
                        )
                    }
                    Spacer(GlanceModifier.height(10.dp))
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "- Expense",
                            modifier = GlanceModifier
                                .defaultWeight()
                                .background(GlanceTheme.colors.errorContainer)
                                .cornerRadius(12.dp)
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                                .clickable(actionStartActivity(addExpenseIntent)),
                            style = TextStyle(
                                color = GlanceTheme.colors.onErrorContainer,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp
                            )
                        )
                        Spacer(GlanceModifier.width(8.dp))
                        Text(
                            text = "+ Income",
                            modifier = GlanceModifier
                                .defaultWeight()
                                .background(GlanceTheme.colors.primaryContainer)
                                .cornerRadius(12.dp)
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                                .clickable(actionStartActivity(addIncomeIntent)),
                            style = TextStyle(
                                color = GlanceTheme.colors.onPrimaryContainer,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp
                            )
                        )
                    }
                }
            }
        }
    }
}

class BalanceSummaryWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BalanceSummaryWidget()
}
