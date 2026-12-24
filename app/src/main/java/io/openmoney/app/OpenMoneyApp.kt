package io.openmoney.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import io.openmoney.app.core.prefs.AppPreferences
import io.openmoney.app.data.backup.BackupManager
import io.openmoney.app.data.backup.CsvManager
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.repository.FinanceRepository
import io.openmoney.app.data.repository.LedgerRepository
import io.openmoney.app.data.repository.ReceiptStorage
import io.openmoney.app.data.worker.AutoBackupWorker
import io.openmoney.app.data.worker.RecurringTransactionWorker

class AppContainer(context: Context) {
    val database: OpenMoneyDatabase = OpenMoneyDatabase.create(context)
    val preferences: AppPreferences = AppPreferences(context)
    val receiptStorage: ReceiptStorage = ReceiptStorage(context)
    val ledgerRepository: LedgerRepository = LedgerRepository(database, receiptStorage)
    val financeRepository: FinanceRepository = FinanceRepository(database, ledgerRepository)
    val backupManager: BackupManager = BackupManager(context, database, ledgerRepository)
    val csvManager: CsvManager = CsvManager(database, ledgerRepository)
}

class OpenMoneyApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        createNotificationChannels()
        runCatching {
            RecurringTransactionWorker.schedule(this)
            AutoBackupWorker.schedule(this)
        }
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val alertsChannel = NotificationChannel(
            CHANNEL_ALERTS,
            getString(R.string.notif_channel_alerts),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.notif_channel_alerts_desc)
        }
        manager.createNotificationChannel(alertsChannel)
    }

    companion object {
        const val CHANNEL_ALERTS = "openmoney_alerts"
    }
}
