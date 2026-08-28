package __MGMT_PKG__

import co.vulcanlabs.library.managers.adspreloading.OptimizedAdsManagerV2
import co.vulcanlabs.library.managers.adspreloading.data.AdFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Await App Open Ads ready, with timeout.
 *
 * Polls [isAdsAvailable] instead of the one-shot `isAvailableFirstAds` flow: loader can be
 * recreated by initLoader, so the flow we subscribed to may never receive the emit. isAdsAvailable
 * re-reads the current loader + SDK-level isAdAvailable(adUnitId), so it's instance-agnostic.
 */
suspend fun OptimizedAdsManagerV2.awaitAOAAvailable(
    placementName: String,
    timeoutMillis: Long = 15_000,
    pollIntervalMillis: Long = 200
): Boolean {
    // loader missing -> wrong placementName or setupDataConfig not called yet
    if (isFirstAdsAvailable(placementName, AdFormat.OPEN) == null) {
        return false
    }

    return withTimeoutOrNull(timeoutMillis) {
        while (!isAdsAvailable(placementName, AdFormat.OPEN)) {
            delay(pollIntervalMillis)
        }
        true
    } ?: false
}
