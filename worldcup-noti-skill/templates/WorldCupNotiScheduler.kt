package __PKG__.worldcup

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Enqueues/cancels the heartbeat. KEEP makes re-running on every RC fetch / app start idempotent;
 * WorkManager persists the work across reboots on its own.
 */
object WorldCupNotiScheduler {

    private const val UNIQUE_NAME = "worldcup_noti_heartbeat"
    private const val INTERVAL_MINUTES = 30L

    fun sync(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (enabled) {
            val request = PeriodicWorkRequestBuilder<WorldCupNotiWorker>(
                INTERVAL_MINUTES, TimeUnit.MINUTES
            ).build()
            wm.enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            wm.cancelUniqueWork(UNIQUE_NAME)
        }
    }
}
