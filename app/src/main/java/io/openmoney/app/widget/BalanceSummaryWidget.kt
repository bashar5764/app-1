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
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.core.prefs.AppPreferences
import io.openmoney.app.data.repository.FinanceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

internal data class BalanceWidgetSnapshot(
    val netWorthText: String,
    val incomeText: String,
    val expenseText: String
)

class BalanceSummaryWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? OpenMoneyApp ?: return
        val snapshot = loadSnapshot(app.container.preferences, app.container.financeRepository)
            ?: BalanceWidgetSnapshot(netWorthText = "—", incomeText = "—", expenseText = "—")

        val appTitle = runCatching { context.getString(R.string.app_name) }.getOrDefault("OpenMoney")
        val expenseLabel = runCatching { context.getString(R.string.widget_action_expense) }.getOrDefault("- Expense")
        val incomeLabel = runCatching { context.getString(R.string.widget_action_income) }.getOrDefault("+ Income")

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
                        text = appTitle,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    )
                    Text(
                        text = snapshot.netWorthText,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Spacer(GlanceModifier.height(6.dp))
                    Row(modifier = GlanceModifier.fillMaxWidth()) {
                        Text(
                            text = snapshot.incomeText,
                            style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 12.sp)
                        )
                        Spacer(GlanceModifier.width(12.dp))
                        Text(
                            text = snapshot.expenseText,
                            style = TextStyle(color = GlanceTheme.colors.error, fontSize = 12.sp)
                        )
                    }
                    Spacer(GlanceModifier.height(10.dp))
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = expenseLabel,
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
                            text = incomeLabel,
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

    internal suspend fun loadSnapshot(
        preferences: AppPreferences,
        financeRepository: FinanceRepository
    ): BalanceWidgetSnapshot? {
        return try {
            val prefs = preferences.preferencesFlow.first()
            val accounts = financeRepository.observeActiveAccounts().first()
            val rates = financeRepository.observeExchangeRatesMap().first()
            val customCurrencies = financeRepository.observeCustomCurrencies().first()
            val baseCurr = CurrencyCatalog.find(prefs.baseCurrency, customCurrencies)

            val netWorth = financeRepository.computeTotalNetWorthBaseMinor(
                accounts, prefs.baseCurrency, rates, customCurrencies
            )
            val monthPeriod = PeriodCalculator.currentPeriod(PeriodType.MONTH, monthStartDay = prefs.monthStartDay)
            val (income, expense) = financeRepository.getCashFlowTotalsForPeriod(
                monthPeriod, prefs.baseCurrency, rates, customCurrencies
            )

            BalanceWidgetSnapshot(
                netWorthText = MoneyMath.formatBidi(netWorth, baseCurr, privacyHidden = prefs.privacyMode),
                incomeText = if (income > 0L) MoneyMath.formatBidi(income, baseCurr, showSign = true, privacyHidden = prefs.privacyMode)
                else MoneyMath.formatBidi(0L, baseCurr, privacyHidden = prefs.privacyMode),
                expenseText = if (expense > 0L) MoneyMath.formatBidi(-expense, baseCurr, privacyHidden = prefs.privacyMode)
                else MoneyMath.formatBidi(0L, baseCurr, privacyHidden = prefs.privacyMode)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}

class BalanceSummaryWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BalanceSummaryWidget()
}
