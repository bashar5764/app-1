package io.openmoney.app.data.worker

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.FinanceRepository
import io.openmoney.app.widget.BalanceSummaryWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class RecurringTransactionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? OpenMoneyApp ?: return Result.success()
        return executeRecurringWork(
            context = applicationContext,
            financeRepository = app.container.financeRepository,
            runAttemptCount = runAttemptCount
        )
    }

    internal suspend fun executeRecurringWork(
        context: Context,
        financeRepository: FinanceRepository,
        runAttemptCount: Int,
        today: LocalDate = LocalDate.now(),
        nowMillis: Long = System.currentTimeMillis()
    ): Result {
        return try {
            val runResult = financeRepository.processDueRecurringRules(nowMillis)
            val customCurrencies = financeRepository.observeCustomCurrencies().first()

            // Notify for remind-to-confirm recurring transactions
            runResult.remindersTriggered.forEach { rule ->
                val curr = CurrencyCatalog.find(rule.currencyCode, customCurrencies)
                val amt = MoneyMath.formatBidi(rule.amountMinor, curr)
                val typeLabel = localizedTransactionType(context, rule.type)
                val body = context.getString(R.string.notif_recurring_due_text, typeLabel, amt)
                postNotification(
                    context = context,
                    tag = TAG_RECURRING,
                    entityId = rule.id,
                    title = rule.title,
                    text = body
                )
            }

            // Notify for credit cards due today or within 2 days (handles month-end wraparound)
            val activeAccounts = financeRepository.observeActiveAccounts().first()
            activeAccounts
                .filter { it.type == AccountType.CREDIT_CARD && it.dueDayOfMonth != null }
                .forEach { card ->
                    val diff = daysUntilDueDay(today, card.dueDayOfMonth!!)
                    if (diff in 0..2 && card.currentBalanceMinor < 0L) {
                        val curr = CurrencyCatalog.find(card.currencyCode, customCurrencies)
                        val owedAmount = if (card.currentBalanceMinor == Long.MIN_VALUE) Long.MAX_VALUE else -card.currentBalanceMinor
                        val owed = MoneyMath.formatBidi(owedAmount, curr)
                        val title = when (diff) {
                            0 -> context.getString(R.string.notif_card_due_today_title, card.name)
                            1 -> context.getString(R.string.notif_card_due_tomorrow_title, card.name)
                            else -> context.resources.getQuantityString(
                                R.plurals.notif_card_due_in_days_title,
                                diff,
                                card.name,
                                diff
                            )
                        }
                        val body = context.getString(R.string.notif_card_due_text, owed)
                        postNotification(
                            context = context,
                            tag = TAG_CARD_DUE,
                            entityId = card.id,
                            title = title,
                            text = body
                        )
                    }
                }

            // Refresh Glance widgets if anything changed
            if (runResult.autoPostedCount > 0) {
                try {
                    BalanceSummaryWidget().updateAll(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort widget refresh
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
        }
    }

    private fun localizedTransactionType(context: Context, type: TransactionType): String {
        val resId = when (type) {
            TransactionType.EXPENSE -> R.string.expense
            TransactionType.INCOME -> R.string.income
            TransactionType.TRANSFER -> R.string.transfer
            TransactionType.ADJUSTMENT -> R.string.adjustment
            TransactionType.DEBT_OUT -> R.string.debt_lent
            TransactionType.DEBT_IN -> R.string.debt_borrowed
        }
        return context.getString(resId)
    }

    private fun postNotification(context: Context, tag: String, entityId: Long, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = Uri.parse("openmoney://notification/$tag/$entityId")
        }
        val requestCode = requestCodeFor(tag, entityId)
        val pi = PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, OpenMoneyApp.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(tag, requestCode, notif) }
    }

    companion object {
        private const val WORK_NAME = "openmoney_recurring_check"
        private const val MAX_RETRIES = 3
        const val TAG_RECURRING = "openmoney_recurring"
        const val TAG_CARD_DUE = "openmoney_card_due"

        internal fun requestCodeFor(tag: String, entityId: Long): Int {
            var z = entityId
            z = (z xor (z ushr 30)) * -4658895280553007687L
            z = (z xor (z ushr 27)) * -7723592293110705685L
            z = z xor (z ushr 31)
            val mixed = (z and 0x1FFF_FFFFL).toInt()
            val tagPrefix = when (tag) {
                TAG_RECURRING -> 0x0000_0000
                TAG_CARD_DUE -> 0x4000_0000
                else -> 0x6000_0000
            }
            return tagPrefix or mixed
        }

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
