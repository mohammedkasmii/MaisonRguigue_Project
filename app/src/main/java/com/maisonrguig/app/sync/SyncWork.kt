package com.maisonrguig.app.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.maisonrguig.app.MaisonRguigApplication
import java.util.concurrent.TimeUnit

/**
 * Background sync with WorkManager: one run as soon as the network allows after each save or at
 * start-up, retried with backoff, plus a periodic run so other tablets' records arrive while the
 * app stays open on one screen. Queued work survives restarts.
 */
class WorkManagerSyncScheduler(private val context: Context) : SyncScheduler {
    private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    override fun requestSync() {
        val request =
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(connected)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_NOW, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun schedulePeriodicSync() {
        val request =
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(connected)
                .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private companion object {
        const val UNIQUE_NOW = "sync-now"
        const val UNIQUE_PERIODIC = "sync-periodic"
    }
}

class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as MaisonRguigApplication
        val outcome = app.syncEngine.syncOnce()
        return when {
            outcome.completed -> Result.success()
            // Not configured or not enrolled: retrying cannot help until staff act.
            !app.syncEngine.isConfigured || outcome.problem == SyncEngine.NOT_ENROLLED -> Result.success()
            runAttemptCount >= MAX_RETRIES -> Result.success()
            else -> Result.retry()
        }
    }

    private companion object {
        // The periodic run takes over after this; nothing is lost because commands stay queued.
        const val MAX_RETRIES = 8
    }
}
