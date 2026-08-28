package __PKG__.worldcup

import androidx.annotation.Keep
import co.vulcanlabs.library.managers.EventInfo // NON-VULCAN: replace with your analytics event base

/** Analytics: a reminder was posted. */
@Keep
class WorldCupNotiFiredEvent(notiId: Int, window: Int) : EventInfo(
    "worldcup_noti_fired",
    mapOf("noti_id" to notiId.toString(), "window" to window.toString())
)

/** Analytics: a reminder was tapped. */
@Keep
class WorldCupNotiClickedEvent(notiId: Int) : EventInfo(
    "worldcup_noti_clicked",
    mapOf("noti_id" to notiId.toString())
)
