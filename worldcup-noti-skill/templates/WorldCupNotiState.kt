package __PKG__.worldcup

import android.content.Context
import androidx.core.content.edit

/**
 * Per-day record of which windows already fired (so heartbeat runs don't double-post) plus
 * foreground/last-active tracking (so reminders skip users who are already engaged).
 * Feature-local prefs -> self-contained and trivially clearable after the campaign.
 */
class WorldCupNotiState(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Windows fired on [today] (yyyy-MM-dd); empty once the date rolls over. */
    fun firedWindows(today: String): Set<Int> {
        if (prefs.getString(KEY_DATE, "") != today) return emptySet()
        return prefs.getString(KEY_WINDOWS, "")
            .orEmpty()
            .split(",")
            .mapNotNull { it.toIntOrNull() }
            .toSet()
    }

    fun markFired(today: String, window: Int) {
        // firedWindows() already returns empty on a new day, so this also resets stale records.
        val updated = firedWindows(today) + window
        prefs.edit {
            putString(KEY_DATE, today)
            putString(KEY_WINDOWS, updated.sorted().joinToString(","))
        }
    }

    /** Records a foreground enter/leave: sets the flag + the activity timestamp together. */
    fun setForeground(active: Boolean) {
        appInForeground = active
        lastForegroundAt = System.currentTimeMillis()
    }

    /** User is "active" if in the app now, or was within the last [withinMinutes]. */
    fun isUserActive(nowMillis: Long, withinMinutes: Int): Boolean =
        appInForeground || (nowMillis - lastForegroundAt) in 0..(withinMinutes * 60_000L)

    private var appInForeground: Boolean
        get() = prefs.getBoolean(KEY_FOREGROUND, false)
        set(value) = prefs.edit { putBoolean(KEY_FOREGROUND, value) }

    private var lastForegroundAt: Long
        get() = prefs.getLong(KEY_LAST_FG, 0L)
        set(value) = prefs.edit { putLong(KEY_LAST_FG, value) }

    companion object {
        private const val PREFS = "worldcup_noti_state"
        private const val KEY_DATE = "fired_date"
        private const val KEY_WINDOWS = "fired_windows"
        private const val KEY_FOREGROUND = "app_foreground"
        private const val KEY_LAST_FG = "last_foreground_at"
    }
}
