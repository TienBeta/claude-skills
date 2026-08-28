---
name: first_aoa_skill
description: Use this skill when the user asks to add a dedicated "first App Open Ad" / "first AOA" / "first-launch open ad" to a vulcanlabs-style Android app — i.e. show a SEPARATE App Open Ad (its own ad unit) on the very first cold start, distinct from the normal cold-start AOA on later launches, gated by a Remote Config flag, with a minimum splash delay and a poll-until-ready helper. Requires an app already using OptimizedAdsManagerV2 (co.vulcanlabs.library) with a cold-start AOA on its splash. Adds AOAExtension.awaitAOAAvailable, OpenAdsPosition.FIRST, the RC keys/accessors + aoa_first placement, and reworks the splash go-next logic. Reports the manual steps (AdMob ad unit, RC flag).
version: 0.1.0
---

# Add a dedicated first-launch App Open Ad ("first AOA")

## What this skill does

On the **very first cold start**, show an App Open Ad from a **dedicated ad unit** (`aoa_first` /
`OpenAdsPosition.FIRST`) instead of the normal cold-start AOA (`aoa_main`). Later launches keep using
the normal one. Driven by Remote Config, with a minimum splash delay and a robust "wait until the ad
is ready (or timeout)" gate.

Reference implementation: `android-lgremote` commit `d9c97d8` — files `AOAExtension.kt`,
`OpenAdsPosition.kt`, `RemoteConfigValues.kt`, `BaseLgSplashActivity.kt`, `MyApplication.kt`.

### Decision tree (what runs on splash)
```
purchased OR !SHOW_ADS                              -> no ad, just min-delay then navigate
enableFirstAOA() && !willShowOpenAds (first launch) -> show OpenAdsPosition.FIRST (aoa_first)
isOpenAdColdStart() && willShowOpenAds (later runs) -> show OpenAdsPosition.MAIN  (aoa_main)
else                                                -> no ad, min-delay then navigate
```
`willShowOpenAds` is the base-lib pref that is **false on the first launch** and becomes true after —
that's how "first launch" is detected.

## Prerequisites (must already exist — detect, don't create)

This is an **add-on** to an existing ad setup. The app must already have:
- `OptimizedAdsManagerV2` (`co.vulcanlabs.library.managers.adspreloading`) wired, with a mediation
  config in RC (key usually `optimized_ads_manager_v2`) and a working **cold-start AOA on the splash**
  (search for `showAppOpenAds(` + `OpenAdsPosition.MAIN`).
- A splash base activity exposing: `optimizedAdsManager`, `getPreference()` (a `BaseSharePreference`
  with `isAppPurchased` + `willShowOpenAds`), `getDestinationIntent()`, and an
  `openActivityAndClearStack(...)`-style navigate.
- `RemoteConfigValues` (vulcanlabs `MyPair` style) + `BuildOption.SHOW_ADS`.

If the app has **no** cold-start AOA / no `OptimizedAdsManagerV2`, stop and tell the user this skill
doesn't apply (it extends an existing AOA flow, it doesn't build ads from scratch).

## 1. Inputs to collect / detect

1. **`TARGET_REPO`** / **`APP_MODULE`** / **`PKG`** — as usual (read `namespace` from `app/build.gradle`).
2. **`MGMT_PKG`** — package holding `RemoteConfigValues` / `OpenAdsPosition` (usually `$PKG.management`).
3. **`SPLASH_BASE`** — the splash (base) activity with the cold-start AOA go-next logic. Grep
   `OpenAdsPosition.MAIN` / `showAppOpenAds` / `coldStartTimeout`.
4. **`MEDIATION_RC_KEY`** — the RC key feeding `OptimizedAdsManagerV2.setupDataConfig` (usually
   `optimized_ads_manager_v2`). Confirm it has an `aoa_main` open placement to mirror.
5. **`AOA_FIRST_AD_UNIT`** — the AdMob App-Open ad unit id for first launch (ask the user; they must
   create it in AdMob). Until provided, leave `__AOA_FIRST_AD_UNIT__` and flag it as a manual step.

Verify `RemoteConfigValues` does **not** already define `ENABLE_FIRST_AOA` (idempotency).

## 2. Drop in the AOA helper

Copy `templates/AOAExtension.kt` → `$APP_MODULE/src/main/java/<MGMT_PKG path>/AOAExtension.kt`,
replacing `__MGMT_PKG__` with `MGMT_PKG`. (It only depends on `OptimizedAdsManagerV2` +
`AdFormat.OPEN`, so it's drop-in for any vulcanlabs ad setup.)

## 3. Add the FIRST placement constant

In `OpenAdsPosition` (create the object if missing):
```kotlin
object OpenAdsPosition {
    const val FIRST = "aoa_first"
    const val MAIN = "aoa_main"
}
```

## 4. Remote Config

In `RemoteConfigValues`:

**a) Add the `aoa_first` placement** to the mediation JSON (`MEDIATION_RC_KEY`, default value). Append
this object to its `placement` array (mirror the existing `aoa_main`, but its own ad unit):
```json
{"name":"aoa_first","format":"open","enable":true,"key":"","ads_id":[{"id":"__AOA_FIRST_AD_UNIT__","priority":0}],"bufferSize":2}
```

**b) Add keys + accessors** (`coldStartTimeout()` / `isOpenAdColdStart()` already exist in such apps):
```kotlin
val DELAY_SPLASH_SCREEN = MyPair<String, Any>("delay_splash_screen", 5000)

val ENABLE_FIRST_AOA = MyPair<String, Any>("enable_aoa_1st", false)

fun splashDelayTime(): Long = try {
    DELAY_SPLASH_SCREEN.second.convert()
} catch (e: Exception) { handleExecption(e); 5000 }

fun enableFirstAOA(): Boolean = try {
    ENABLE_FIRST_AOA.second.convert()
} catch (e: Exception) { handleExecption(e); false }
```

**c) Register** both keys in the Application's `getRemoteConfigList()`:
```kotlin
RemoteConfigValues.ENABLE_FIRST_AOA,
RemoteConfigValues.DELAY_SPLASH_SCREEN,
```

## 5. Rework the splash go-next logic

In `SPLASH_BASE`, replace the existing cold-start go-next / `showOpenAdsAndFinish` with the
placement-aware version below. Keep the class's existing `onCreate` observers and abstract members.

```kotlin
import __MGMT_PKG__.awaitAOAAvailable
import __MGMT_PKG__.OpenAdsPosition
import __MGMT_PKG__.RemoteConfigValues
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private var goNextJob: Job? = null

// call this from wherever the splash currently decides to navigate (e.g. onNextAction()).
private fun handleGoNext() {
    cancelGoNextJob()
    val minDelay = RemoteConfigValues.splashDelayTime()
    val aoaPlacementName = coldStartOpenAdsPlacement()
    if (aoaPlacementName == null) {
        goNextJob = lifecycleScope.launch(Dispatchers.Main) {
            delay(minDelay)
            goToDestination()
        }
        return
    }
    showOpenAdsAndFinish(aoaPlacementName, minDelay)
}

private fun coldStartOpenAdsPlacement(): String? {
    if (getPreference().isAppPurchased || !BuildOption.SHOW_ADS) return null
    if (RemoteConfigValues.enableFirstAOA() && !getPreference().willShowOpenAds) {
        return OpenAdsPosition.FIRST // first launch only
    }
    return if (RemoteConfigValues.isOpenAdColdStart() && getPreference().willShowOpenAds) {
        OpenAdsPosition.MAIN // later launches
    } else null
}

private fun showOpenAdsAndFinish(aoaPlacementName: String, minDelay: Long) {
    if (isFinishing || isDestroyed) return
    val timeOut = RemoteConfigValues.coldStartTimeout()
    val activityRef = WeakReference(this)
    goNextJob = lifecycleScope.launch(Dispatchers.Main) {
        val minDelayJob = launch { delay(minDelay) }
        val adReady = optimizedAdsManager.awaitAOAAvailable(
            placementName = aoaPlacementName,
            timeoutMillis = timeOut
        )
        minDelayJob.join() // enforce minimum splash delay
        val activity = activityRef.get() ?: return@launch
        if (!adReady) { goToDestination(); return@launch }
        val status = optimizedAdsManager.showAppOpenAds(
            activity = activity,
            placementName = aoaPlacementName,
            extraInfo = mutableMapOf("position" to "aoa_cold_start"),
            onDismiss = { goToDestination() }
        )
        if (!status) goToDestination()
    }
}

private fun goToDestination() {
    openActivityAndClearStack(getDestinationIntent())
}

private fun cancelGoNextJob() {
    goNextJob?.cancel()
    goNextJob = null
}
// also: override onDestroy { cancelGoNextJob(); super.onDestroy() }
```

Notes when integrating:
- Replace the old `jobTimeoutAOA` / fixed `DELAY_TIME` fields + `cancelTimeoutAOA()` with `goNextJob`
  + `cancelGoNextJob()`; update `onDestroy`.
- Use the host's actual navigate method name in `goToDestination()` (`openActivityAndClearStack`,
  `goToMain`, etc.) and its real `optimizedAdsManager` reference.
- If the app has launcher shortcuts / deep links that should skip the splash ad, add an early
  `if (fastForwardToDestination()) { goNextJob = lifecycleScope.launch(Dispatchers.Main){ goToDestination() }; return }`
  at the top of `handleGoNext()` (orthogonal to first-AOA; only if such a hook exists).

## 6. Verify

- `./gradlew :$APP_MODULE:compile<Variant>Kotlin`.
- Sanity: grep that no `__…__` placeholder survives; `aoa_first` exists in the mediation default JSON;
  both RC keys are registered in `getRemoteConfigList()`.

## 7. Manual steps to report (don't automate)

1. **AdMob ad unit** — create an App-Open ad unit for first launch and put its id into the `aoa_first`
   placement (replace `__AOA_FIRST_AD_UNIT__` in the bundled default **and** in the live
   `optimized_ads_manager_v2` RC value).
2. **Enable** — set RC `enable_aoa_1st = true`. Default is `false` (feature ships dark; the normal
   cold-start AOA is unaffected).
3. **Splash delay** — tune RC `delay_splash_screen` (default 5000 ms) and `cold_start_timeout` if needed.
4. **First-launch semantics** — first AOA only fires while `willShowOpenAds == false` (the genuine
   first cold start). Reinstall / clear app data to retest.

## 8. Don't do

- Don't run `git add` / `git commit` — leave changes unstaged for review.
- Don't enable by default — RC default `enable_aoa_1st = false`.
- Don't touch the existing `aoa_main` cold-start flow except to route it through the new
  `coldStartOpenAdsPlacement()` branch.
- Don't build an ad system from scratch — if `OptimizedAdsManagerV2` / a cold-start AOA isn't present,
  stop and say so.
- Don't leave `__…__` placeholders.

## 9. Output format

```
Added: AOAExtension.kt (awaitAOAAvailable)
Patched: OpenAdsPosition (+FIRST), RemoteConfigValues (enable_aoa_1st, delay_splash_screen, aoa_first placement),
         <Application> (registered 2 RC keys), <SplashBase> (placement-aware go-next)
Build: compile PASS

Manual steps:
1. AdMob ad unit id for aoa_first
2. RC enable_aoa_1st = true
...
```

Keep it short — confirm what changed; point to `android-lgremote` commit `d9c97d8` for the reference diff.
