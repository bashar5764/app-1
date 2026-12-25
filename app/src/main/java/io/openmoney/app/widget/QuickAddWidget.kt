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
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import io.openmoney.app.MainActivity
import io.openmoney.app.R

class QuickAddWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val expenseLabel = runCatching { context.getString(R.string.widget_action_expense) }.getOrDefault("- Expense")
        val incomeLabel = runCatching { context.getString(R.string.widget_action_income) }.getOrDefault("+ Income")
        val moveLabel = runCatching { context.getString(R.string.widget_action_transfer) }.getOrDefault("⇄ Move")

        val expenseIntent = Intent(context, MainActivity::class.java).apply { action = MainActivity.ACTION_QUICK_EXPENSE }
        val incomeIntent = Intent(context, MainActivity::class.java).apply { action = MainActivity.ACTION_QUICK_INCOME }
        val transferIntent = Intent(context, MainActivity::class.java).apply { action = MainActivity.ACTION_QUICK_TRANSFER }

        provideContent {
            GlanceTheme {
                Row(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(GlanceTheme.colors.surface)
                        .cornerRadius(18.dp)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = expenseLabel,
                        modifier = GlanceModifier
                            .defaultWeight()
                            .background(GlanceTheme.colors.errorContainer)
                            .cornerRadius(12.dp)
                            .padding(horizontal = 8.dp, vertical = 12.dp)
                            .clickable(actionStartActivity(expenseIntent)),
                        style = TextStyle(color = GlanceTheme.colors.onErrorContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    )
                    Spacer(GlanceModifier.width(8.dp))
                    Text(
                        text = incomeLabel,
                        modifier = GlanceModifier
                            .defaultWeight()
                            .background(GlanceTheme.colors.primaryContainer)
                            .cornerRadius(12.dp)
                            .padding(horizontal = 8.dp, vertical = 12.dp)
                            .clickable(actionStartActivity(incomeIntent)),
                        style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    )
                    Spacer(GlanceModifier.width(8.dp))
                    Text(
                        text = moveLabel,
                        modifier = GlanceModifier
                            .defaultWeight()
                            .background(GlanceTheme.colors.secondaryContainer)
                            .cornerRadius(12.dp)
                            .padding(horizontal = 8.dp, vertical = 12.dp)
                            .clickable(actionStartActivity(transferIntent)),
                        style = TextStyle(color = GlanceTheme.colors.onSecondaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
    }
}

class QuickAddWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickAddWidget()
}
