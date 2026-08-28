package __PKG__.worldcup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import __PKG__.management.RemoteConfigValues // NON-VULCAN: point at your RC accessor
import co.vulcanlabs.library.extension.handleExecption // NON-VULCAN: replace with your crash logger
import co.vulcanlabs.library.managers.BaseEventTrackingManager // NON-VULCAN: replace with your analytics type
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.Calendar
import java.util.Locale

/**
 * Heartbeat worker (~every 30 min). On each run it fires at most one due window's reminder, then stops.
 * Plain CoroutineWorker (no @HiltWorker) -> deps pulled via EntryPoint, so no WorkManager-Hilt wiring needed.
 */
class WorldCupNotiWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun eventTrackingManager(): BaseEventTrackingManager
    }

    override suspend fun doWork(): Result {
        try {
            // Re-check the flag at run time: it may have been turned off after this work was enqueued.
            if (!RemoteConfigValues.isWorldCupNotiEnabled()) return Result.success()

            val config = RemoteConfigValues.getWorldCupNotiConfig()
            val now = Calendar.getInstance() // device-local time + timezone
            val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            // Locale.US -> ASCII digits, so the date key compares consistently across locales.
            val today = String.format(
                Locale.US, "%04d-%02d-%02d",
                now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH)
            )

            val state = WorldCupNotiState(applicationContext)
            val windowIndex = WorldCupWindowResolver.resolve(
                windows = config.windows,
                graceMinutes = config.graceMinutes,
                nowMinutes = nowMinutes,
                fired = state.firedWindows(today)
            ) ?: return Result.success()

            // Re-engagement targets inactive users: skip if they're in the app or were just active.
            // This also collapses any Doze-flushed backlog into a no-op when the user opens the app.
            if (state.isUserActive(System.currentTimeMillis(), ACTIVE_SUPPRESS_MINUTES)) {
                return Result.success()
            }

            val factory = WorldCupNotificationFactory(applicationContext)
            if (!factory.areNotificationsAllowed()) return Result.success() // perm off -> silent skip

            val message = WorldCupMessagePicker.pick(config.messages) ?: return Result.success()

            factory.show(windowIndex, message)
            state.markFired(today, windowIndex) // mark only after a successful post
            entryPoint().eventTrackingManager()
                .logEvent(WorldCupNotiFiredEvent(message.id, windowIndex))
        } catch (e: Exception) {
            handleExecption(e) // don't retry-storm a heartbeat; the next run will try again
        }
        return Result.success()
    }

    private fun entryPoint(): Deps =
        EntryPointAccessors.fromApplication(applicationContext, Deps::class.java)

    companion object {
        // If the user was active within this many minutes, skip the reminder (don't nag active users).
        private const val ACTIVE_SUPPRESS_MINUTES = 60
    }
}
