package __PKG__.worldcup

import com.google.gson.annotations.SerializedName

/**
 * RC-backed config for World Cup reminder notifications.
 * @SerializedName is required: release builds minify and would otherwise rename fields and break Gson.
 */
data class WorldCupNotiConfig(
    @SerializedName("graceMinutes") val graceMinutes: Int = DEFAULT_GRACE,
    @SerializedName("windows") val windows: List<String> = emptyList(), // local time, "HH:mm"
    @SerializedName("messages") val messages: List<WorldCupMessage> = emptyList()
) {
    companion object {
        const val DEFAULT_GRACE = 60

        // Bundled fallback: used before first RC fetch / when RC json is malformed. Replace with real copy.
        fun default() = WorldCupNotiConfig(
            graceMinutes = DEFAULT_GRACE,
            windows = listOf("12:00", "15:00", "18:00", "21:00"),
            messages = (1..20).map {
                WorldCupMessage(it, "World Cup Reminders", "Placeholder message #$it")
            }
        )
    }
}

data class WorldCupMessage(
    @SerializedName("id") val id: Int = 0, // stable 1..N, logged to Analytics
    @SerializedName("title") val title: String = "",
    @SerializedName("body") val body: String = ""
)
