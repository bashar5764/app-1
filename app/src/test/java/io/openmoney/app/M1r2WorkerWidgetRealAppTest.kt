package io.openmoney.app

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.AccountType
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.worker.AutoBackupWorker
import io.openmoney.app.data.worker.RecurringTransactionWorker
import io.openmoney.app.widget.BalanceSummaryWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = OpenMoneyApp::class)
class M1r2WorkerWidgetRealAppTest {

    @Test
    fun autoBackupWorkerExecutesRealOpenMoneyAppBranches() = runTest {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val prefs = app.container.preferences

        // Disabled branch returns success
        prefs.setAutoBackupConfig(treeUri = "", enabled = false, retention = 7)
        val disabledWorker = TestListenableWorkerBuilder<AutoBackupWorker>(app).build()
        assertEquals(ListenableWorker.Result.success(), disabledWorker.doWork())

        // Non-content URI (file://) fails immediately without retrying
        prefs.setAutoBackupConfig(treeUri = Uri.parse("file:///tmp").toString(), enabled = true, retention = 7)
        val fileUriWorker = TestListenableWorkerBuilder<AutoBackupWorker>(app).build()
        assertEquals(ListenableWorker.Result.failure(), fileUriWorker.doWork())

        // Missing persisted permission on content:// URI fails immediately
        prefs.setAutoBackupConfig(
            treeUri = Uri.parse("content://com.example.docs/tree/missing").toString(),
            enabled = true,
            retention = 7
        )
        val missingPermWorker = TestListenableWorkerBuilder<AutoBackupWorker>(app).build()
        assertEquals(ListenableWorker.Result.failure(), missingPermWorker.doWork())

        // Reset clean
        prefs.setAutoBackupConfig(treeUri = "", enabled = false, retention = 7)
    }

    @Test
    fun recurringWorkerAndBalanceWidgetExecuteRealOpenMoneyAppDbPaths() = runTest {
        val app = ApplicationProvider.getApplicationContext<OpenMoneyApp>()
        val container = app.container
        withContext(Dispatchers.IO) {
            container.database.clearAllTables()
        }

        val zone = ZoneId.systemDefault()
        val pastDue = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
        val accId = container.ledgerRepository.saveAccount(
            AccountEntity(name = "Main", currencyCode = "USD", initialBalanceMinor = 500_00L)
        )
        container.ledgerRepository.saveAccount(
            AccountEntity(
                name = "Visa",
                type = AccountType.CREDIT_CARD,
                currencyCode = "USD",
                initialBalanceMinor = -120_00L,
                dueDayOfMonth = LocalDate.now().plusDays(1).dayOfMonth
            )
        )
        container.financeRepository.saveRecurringRule(
            RecurringRuleEntity(
                title = "AutoRent",
                type = TransactionType.EXPENSE,
                accountId = accId,
                amountMinor = 50_00L,
                currencyCode = "USD",
                frequency = RecurrenceFrequency.MONTHLY,
                nextDueMillis = pastDue,
                autoPost = true
            )
        )
        container.financeRepository.saveRecurringRule(
            RecurringRuleEntity(
                title = "RemindSub",
                type = TransactionType.EXPENSE,
                accountId = accId,
                amountMinor = 10_00L,
                currencyCode = "USD",
                frequency = RecurrenceFrequency.MONTHLY,
                nextDueMillis = pastDue,
                autoPost = false
            )
        )

        val worker = TestListenableWorkerBuilder<RecurringTransactionWorker>(app).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        // Auto-post executed inside real OpenMoneyApp worker path (500 - 50 = 450)
        assertEquals(450_00L, container.database.accountDao().getById(accId)!!.currentBalanceMinor)
        // Remind-to-confirm rule transitioned to pendingConfirmation = true
        val rules = container.financeRepository.observeRecurringRules().first()
        assertTrue(rules.first { it.title == "RemindSub" }.pendingConfirmation)

        // BalanceSummaryWidget.loadSnapshot executes real DB + period cashflow path
        container.preferences.setBaseCurrency("USD")
        container.preferences.setPrivacyMode(false)
        val snapshot = BalanceSummaryWidget().loadSnapshot(container.preferences, container.financeRepository)
        assertNotNull(snapshot)
        // Net worth = 450 - 120 = 330
        assertTrue("Expected $330.00 in ${snapshot!!.netWorthText}", snapshot.netWorthText.contains("330.00"))
        assertTrue("Expected -$50.00 in ${snapshot.expenseText}", snapshot.expenseText.contains("50.00"))

        // Privacy mode masks values
        container.preferences.setPrivacyMode(true)
        val hidden = BalanceSummaryWidget().loadSnapshot(container.preferences, container.financeRepository)
        assertTrue(hidden!!.netWorthText.contains("••••"))
        container.preferences.setPrivacyMode(false)
    }
}
