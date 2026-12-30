package org.phrame.promop

import android.content.Context
import androidx.work.*
import java.util.concurrent.TimeUnit

/**
 * Sends the last few days of Health Connect data to Promop on its own, about every hour while
 * the phone has a network (and each time the app is opened). A few days, not 30: records can arrive late from a watch, and Promop
 * keeps one row per record id, so overlap is harmless.
 */
class HealthSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = PrefsStore(applicationContext)
        val base = PromopApi.normalized(store.host)
        if (!store.onboarded || store.userId == null || base == null) return Result.success()
        val hc = HealthConnect(applicationContext)
        if (hc.availability != HealthConnect.Availability.READY) return Result.success()
        // Without these the phone would refuse the read; the patient can grant them in the app.
        if (!hc.hasAllPermissions() || !hc.canReadInBackground()) return Result.success()
        return try {
            val data = hc.read(days = DAYS)
            PromopApi(store).sync(base, HealthPayload.bodies(data.records, data.sleep, data.workouts))
            Result.success()
        } catch (e: ApiException) {
            // 401/403: signed out or switched off; retrying cannot help. Anything else may pass.
            if (e.code == 401 || e.code == 403) Result.failure() else Result.retry()
        } catch (_: SecurityException) {
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val NAME = "health-connect-sync"
        const val DAYS = 3L

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<HealthSyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun cancel(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(NAME) }
    }
}
