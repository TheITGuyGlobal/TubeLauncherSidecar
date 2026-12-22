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

/** One refresh in the background. As the TV starts, it waits as long as the settings say. */
class RefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val sidecar = applicationContext.sidecar
        val wait = sidecar.store.get().settings.startDelayMinutes
        val quietLeft = TimeUnit.MINUTES.toMillis(wait.toLong()) - SystemClock.elapsedRealtime()
        if (quietLeft > 0) afterStart(quietLeft) else sidecar.refresh()
        return Result.success()
    }

    /** One such job is enough. If this is it (the TV started again before it ran), the next one follows it. */
    private fun afterStart(waitMs: Long) {
        val policy = if (AFTER_START in tags) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        enqueue(applicationContext, AFTER_START, policy, waitMs)
    }

    companion object {
        private const val AFTER_START = "after start"

        /** The shortest wait in the settings: in this time, a request does not even start the worker. */
        private val SHORTEST_WAIT_MS = TimeUnit.MINUTES.toMillis(1)
        private const val EVERY_HOURS = 1L
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun once(context: Context) =
            enqueue(context, "refresh", ExistingWorkPolicy.KEEP, (SHORTEST_WAIT_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0))

        private fun enqueue(context: Context, name: String, policy: ExistingWorkPolicy, waitMs: Long) {
            val work = OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(online).addTag(name)
                .setInitialDelay(waitMs, TimeUnit.MILLISECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork(name, policy, work)
        }

        /** For a launcher that does not ask. */
        fun hourly(context: Context) {
            val work = PeriodicWorkRequestBuilder<RefreshWorker>(EVERY_HOURS, TimeUnit.HOURS).setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("hourly", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}
