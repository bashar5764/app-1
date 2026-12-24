package io.openmoney.app.data.worker

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.openmoney.app.MainActivity
import io.openmoney.app.OpenMoneyApp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.data.local.AccountType
import io.openmoney.app.widget.BalanceSummaryWidget
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class RecurringTransactionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? OpenMoneyApp ?: return Result.success()
        val container = app.container

        val runResult = container.financeRepository.processDueRecurringRules()
        val customCurrencies = container.financeRepository.observeCustomCurrencies().first()

        // Notify for remind-to-confirm recurring transactions
        runResult.remindersTriggered.forEach { rule ->
            val curr = CurrencyCatalog.find(rule.currencyCode, customCurrencies)
            val amt = MoneyMath.format(rule.amountMinor, curr)
            postNotification(
                id = 2000 + rule.id.toInt(),
                title = rule.title,
                text = "Scheduled ${rule.type.name.lowercase()} ($amt) is due. Tap to confirm."
            )
        }

        // Notify for credit cards due today or within 2 days (handles month-end wraparound)
        val today = LocalDate.now()
        val activeAccounts = container.financeRepository.observeActiveAccounts().first()
        activeAccounts
            .filter { it.type == AccountType.CREDIT_CARD && it.dueDayOfMonth != null }
            .forEach { card ->
                val diff = daysUntilDueDay(today, card.dueDayOfMonth!!)
                if (diff in 0..2 && card.currentBalanceMinor < 0L) {
                    val curr = CurrencyCatalog.find(card.currencyCode, customCurrencies)
                    val owed = MoneyMath.format(-card.currentBalanceMinor, curr)
                    val whenLabel = when (diff) {
                        0 -> "today"
                        1 -> "tomorrow"
                        else -> "in $diff days"
                    }
                    postNotification(
                        id = 3000 + card.id.toInt(),
                        title = "${card.name} bill due $whenLabel",
                        text = "Current balance owed: $owed"
                    )
                }
            }

        // Refresh Glance widgets if anything changed
        if (runResult.autoPostedCount > 0) {
            runCatching { BalanceSummaryWidget().updateAll(applicationContext) }
        }
        return Result.success()
    }

    private fun postNotification(id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            applicationContext,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(applicationContext, OpenMoneyApp.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(applicationContext).notify(id, notif) }
    }

    companion object {
        private const val WORK_NAME = "openmoney_recurring_check"

        fun daysUntilDueDay(today: LocalDate, dueDayOfMonth: Int): Int {
            val safeDueThisMonth = dueDayOfMonth.coerceIn(1, today.lengthOfMonth())
            val thisMonthDue = today.withDayOfMonth(safeDueThisMonth)
            val nextDue = if (!thisMonthDue.isBefore(today)) {
                thisMonthDue
            } else {
                val nextMonth = today.plusMonths(1)
                nextMonth.withDayOfMonth(dueDayOfMonth.coerceIn(1, nextMonth.lengthOfMonth()))
            }
            return java.time.temporal.ChronoUnit.DAYS.between(today, nextDue).toInt()
        }

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<RecurringTransactionWorker>(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
