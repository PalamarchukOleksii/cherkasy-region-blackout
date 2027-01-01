package ua.blackout.cherkasy.work

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ua.blackout.cherkasy.data.ScheduleRepository
import java.util.concurrent.TimeUnit

class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val snapshot = ScheduleRepository.refresh(applicationContext)
        TickScheduler.schedule(applicationContext)
        Updates.render(applicationContext)
        if (snapshot.lastError == null) return Result.success()
        // Only the catch-up work retries itself; the others hand over to it.
        if (CATCH_UP in tags) return if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        catchUp(applicationContext)
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "refresh-periodic"
        private const val NOW = "refresh-now"
        private const val CATCH_UP = "refresh-catch-up"
        private const val MAX_RETRIES = 5 // 30 s, 1, 2, 4, 8 min; then the next tick or period takes over
        private const val STALE_MS = 25 * 60_000L

        private val online = Constraints(requiredNetworkType = NetworkType.CONNECTED)

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(30, TimeUnit.MINUTES)
                .setConstraints(online)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Manual refresh: no network constraint, so an offline attempt fails fast and shows the error. */
        fun refreshNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>().expedited().build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, request)
        }

        /** Fetches if the last successful fetch is older than it should be by now. */
        fun refreshIfStale(context: Context) {
            val age = System.currentTimeMillis() - (ScheduleRepository.snapshot(context).value?.fetchedAt ?: 0)
            // A negative age means the clock was moved back.
            if (age !in 0..STALE_MS) catchUp(context)
        }

        /** Runs as soon as there is a network, and retries with growing pauses while the site fails. */
        private fun catchUp(context: Context) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .addTag(CATCH_UP)
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .expedited()
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(CATCH_UP, ExistingWorkPolicy.KEEP, request)
        }

        /** Before Android 12 expedited work needs a foreground-service notification; not worth it here. */
        private fun OneTimeWorkRequest.Builder.expedited() = apply {
            if (Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
            WorkManager.getInstance(context).cancelUniqueWork(CATCH_UP)
        }
    }
}
