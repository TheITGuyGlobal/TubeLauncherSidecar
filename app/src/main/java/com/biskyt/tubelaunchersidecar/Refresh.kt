package com.biskyt.tubelaunchersidecar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** MyTVLauncher asks for new cards. It does not wait for them: the work is done later, in the background. */
class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "${context.packageName}.action.REFRESH_HOME_ROWS") RefreshWorker.once(context)
    }
}

/** One refresh in the background. As the TV starts, it waits until the TV had time to show its home screen. */
class RefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (quietLeft() > 0) return Result.retry()
        applicationContext.sidecar.refresh()
        return Result.success()
    }

    companion object {
        private const val START_QUIET_MS = 120_000L
        private const val EVERY_HOURS = 1L
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        private fun quietLeft() = (START_QUIET_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0)

        fun once(context: Context) {
            val work = OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(online)
                .setInitialDelay(quietLeft(), TimeUnit.MILLISECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("refresh", ExistingWorkPolicy.KEEP, work)
        }

        /** For a launcher that does not ask. */
        fun hourly(context: Context) {
            val work = PeriodicWorkRequestBuilder<RefreshWorker>(EVERY_HOURS, TimeUnit.HOURS).setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("hourly", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}
