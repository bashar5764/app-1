package io.openmoney.app.data.worker

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.openmoney.app.OpenMoneyApp
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class AutoBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? OpenMoneyApp ?: return Result.success()
        val prefs = app.container.preferences.preferencesFlow.first()
        if (!prefs.autoBackupEnabled || prefs.autoBackupTreeUri.isBlank()) {
            return Result.success()
        }
        val uri = runCatching { Uri.parse(prefs.autoBackupTreeUri) }.getOrNull() ?: return Result.success()
        app.container.backupManager.runAutoBackupToFolder(uri, prefs.autoBackupRetention)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "openmoney_auto_backup"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<AutoBackupWorker>(24, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
