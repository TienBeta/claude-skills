package __PKG__.worldcup

/**
 * Decides which window (if any) is due to fire right now. Pure: caller passes local time + fired set,
 * so timezone/DST handling stays in the worker and this stays unit-testable.
 *
 * A window is fireable when now is within [start, start + grace] and it hasn't fired today.
 * grace doubles as the "fire late vs skip" budget: missed by <= grace -> still fires, else skipped.
 * Windows are assumed within a single day (no midnight wrap).
 */
object WorldCupWindowResolver {

    fun resolve(
        windows: List<String>,
        graceMinutes: Int,
        nowMinutes: Int, // minutes since local midnight
        fired: Set<Int>
    ): Int? {
        windows.forEachIndexed { index, raw ->
            if (index in fired) return@forEachIndexed
            val start = parseMinutes(raw) ?: return@forEachIndexed
            if (nowMinutes in start..(start + graceMinutes)) return index
        }
        return null
    }

    private fun parseMinutes(hhmm: String): Int? {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }
}
