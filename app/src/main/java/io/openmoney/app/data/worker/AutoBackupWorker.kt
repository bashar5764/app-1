package io.openmoney.app.data.worker

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.openmoney.app.OpenMoneyApp
import io.openmoney.app.core.prefs.AppPreferences
import io.openmoney.app.data.backup.BackupManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class AutoBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? OpenMoneyApp ?: return Result.success()
        return executeAutoBackup(
            preferences = app.container.preferences,
            backupManager = app.container.backupManager,
            runAttemptCount = runAttemptCount
        )
    }

    internal suspend fun executeAutoBackup(
        preferences: AppPreferences,
        backupManager: BackupManager,
        runAttemptCount: Int
    ): Result {
        return try {
            val prefs = preferences.preferencesFlow.first()
            if (!prefs.autoBackupEnabled || prefs.autoBackupTreeUri.isBlank()) {
                return Result.success()
            }
            val uri = runCatching { Uri.parse(prefs.autoBackupTreeUri) }.getOrNull()
                ?: return Result.failure()
            if (!backupManager.hasPersistedWritePermission(uri)) {
                return Result.failure()
            }
            val ok = backupManager.runAutoBackupToFolder(uri, prefs.autoBackupRetention)
            when {
                ok -> Result.success()
                runAttemptCount < MAX_RETRIES -> Result.retry()
                else -> Result.failure()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            Result.failure()
        } catch (_: IllegalArgumentException) {
            Result.failure()
        } catch (_: Exception) {
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val MAX_RETRIES = 3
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
