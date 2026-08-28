---
name: ads-events-audit
description: Use this skill when the user asks to audit / list / map where ads are shown and which analytics events are tracked in a vulcanlabs-style Android app — e.g. "list everywhere showInterstitialAd is called with its show logic", "do the same for setupBannerAds / native ads / App Open Ads (AOA) / reward ads", "audit the Direct Store / paywall flow (which triggers open it, which screen variant, what events)", "list the event tracking for which features users use", or "export the events so I can paste into Excel". Read-only investigation: it greps call sites, reads the surrounding show-gate logic, resolves placement/eventType constants, enumerates EventInfo subclasses grouped by feature, and produces both a human summary and a tab-separated table for spreadsheets. Built for apps using co.vulcanlabs.library OptimizedAdsManagerV2 + EventInfo, but the grep recipe adapts to any Android repo.
version: 0.1.0
---

# Audit ads placements & analytics events in an Android app

## What this skill does

A **read-only audit** of a vulcanlabs-style Android app that answers these recurring asks from devs/MKT:

1. **Interstitial ads** — every `showInterstitialAd` call site, its show gate, and its `eventType`/position.
2. **Banner ads** — every `setupBannerAds` call site, its `BannerAdsPosition`, and its show gate.
3. **Native ads** — every `loadNativeAdSus` / `setupNativeAds` call site, its `NativeAdsPosition`, and how the loaded ad is rendered.
4. **App Open Ads (AOA)** — every `showAppOpenAds` call site, its `OpenAdsPosition`, the `position` tag, and the cold-start vs resume gate.
5. **Reward ads** — every reward show/load call site, its placement, and the unlock/quota flow — **plus** an explicit check whether reward is actually wired or just scaffolded.
6. **Direct Store / paywall flow** — every `openDirectStore` trigger (`DSFlow`), which DS screen variant opens, the gates/blocks, and the impression→click events.
7. **Event tracking** — every analytics event (`EventInfo` subclass), grouped by feature, so MKT can see "which features users use".

Output is **two parts per section**: (a) a readable table/summary, and (b) a **Tab-separated block** the user can copy straight into Excel/Sheets.

This skill writes no code and changes no files. It only greps + reads + reports.

## When it fits

Targets **vulcanlabs-style** apps that provide:
- `co.vulcanlabs.library` with `OptimizedAdsManagerV2` (methods `showInterstitialAds`, `setupBannerAds`, `setupNativeAds`, `showAppOpenAds`, `isAdsAvailable`/`isFirstAdsAvailable`) and `EventInfo` (base for analytics events, ctor `EventInfo(name, map)`).
- App-local wrapper extensions, commonly in `utils/Extension.kt` / `utils/ViewExtension.kt` / `management/AOAExtension.kt`:
  - `OptimizedAdsManagerV2.showInterstitialAd(activity, eventType, showNow=false, actionWhenAdsClosed=null)`
  - `OptimizedAdsManagerV2.loadNativeAdSus(billingClientManager, placement=NativeAdsPosition.OTHERS)`
  - `OptimizedAdsManagerV2.awaitAOAAvailable(placementName, timeoutMillis, pollIntervalMillis)` (poll-until-ready for AOA)
- Placement constant objects: `InterAdsPosition`, `BannerAdsPosition`, `NativeAdsPosition`, `OpenAdsPosition`, and an `InterstitialThreshold` object for interstitial `eventType` strings (often in `management/`).
- A `billingClientManager.isAppPurchased` gate guarding most ad calls.

If names differ (e.g. no wrapper extension, different manager class), keep the same recipe but adjust the grep targets — detect first, don't assume. See [§6](#6-adapting-to-a-different-app).

## 0. Inputs to detect

Prefer reading the repo over asking:
1. **`TARGET_REPO`** — destination project (default: cwd).
2. **`SRC_ROOT`** — Kotlin source root, usually `app/src/main/java`.
3. **`PKG`** — app package from `app/build.gradle(.kts)` `namespace`.

Confirm the manager/extension names exist before running the full audit:
```bash
grep -rn "OptimizedAdsManagerV2\|showInterstitialAd\|setupBannerAds\|loadNativeAdSus\|showAppOpenAds\|openDirectStore\|: EventInfo(" app/src/main/java | head
```
Note: pass paths to grep directly — the zsh in this environment errors on `--include=*.kt` ("no matches found"); use `grep -rn <pattern> <dir>` and the dir already contains only Kotlin.

## 1. Interstitial ads

**Find call sites + the wrapper definition:**
```bash
grep -rn "showInterstitialAd" app/src/main/java
```
The first hit is usually the wrapper `fun OptimizedAdsManagerV2.showInterstitialAd(...)`. Read it to record defaults: `showNow` (→ `skipInterval`), `placementName` (e.g. `InterAdsPosition.ALL`), and that `eventType` is passed as `extraInfo["position"]`.

**Resolve the eventType constants:**
```bash
grep -rln "object InterstitialThreshold" app/src/main/java | xargs grep -n "const val"
```

**For each call site**, read ~10 lines around it and capture:
- **File:line**
- **eventType** (the `InterstitialThreshold.xxx` constant) and its string value
- **Show gate** — the surrounding condition. Look for, and write down, ALL of these when present:
  - `!billingClientManager.isAppPurchased` (premium gate — nearly always present)
  - a Remote Config flag (e.g. `RemoteConfigValues.SHOW_INTER_AD_AFTER_... == true`)
  - a quota gate (`quotaManager.onEvent(DAILY_LIMIT_xxx)`) — note the "else → openDirectStore" branch
  - the trigger (which callback/user action: tab switch, cast success, connect success, app launch, screen open via `initAds()`, etc.)
  - whether `showNow=true` or an `actionWhenAdsClosed` callback is passed (usually neither)

## 2. Banner ads

```bash
grep -rn "setupBannerAds" app/src/main/java
grep -rln "object BannerAdsPosition" app/src/main/java | xargs grep -n "const val"
```
`setupBannerAds` is typically the **SDK method directly** (no app wrapper). Signature seen in the field: `setupBannerAds(activity, adContainer, placementName, onAdsPoll)`.

For each call site capture: **File:line**, **position** (`BannerAdsPosition.MAIN/COLLAPSIBLE/SPLASH`), and the **show gate**:
- `!isAppPurchased` (and note the common `isAppPurchasedLiveData.observe { ... else removeAllViews() }` pattern — banner is torn down at runtime when the user buys).
- RC/condition gates: `RemoteConfigValues.showSplashBanner()`, `mySharePreference.stopShowOnboard`, `bannerAdsCountViewModel.isValidToRequestNewBannerAds()`.
- "wait until ready" pattern: `isFirstAdsAvailable(MAIN, BANNER).collect { isReady -> ... }`.
- reload-after-DirectStore: a `setupBannerAds` inside `onActivityResult` on `BaseDirectStore.REQUEST_CODE`.

## 3. Native ads

```bash
grep -rn "loadNativeAdSus" app/src/main/java
grep -rln "object NativeAdsPosition" app/src/main/java | xargs grep -n "const val"
```
Read the wrapper `suspend fun OptimizedAdsManagerV2.loadNativeAdSus(...)`: it returns `null` if `isAppPurchased` or `placement.isEmpty()`, else suspends on `setupNativeAds(placementName, onResult)`.

For each call site capture **File:line**, **placement** (default `OTHERS`, or `ONBOARD`, etc.), and the **render logic**, which falls into recognizable patterns:
- **List-insert** (ViewModels): `loadAdAndInsertToList(index, step)` → caches in `mapNativeAds[index]`, inserts the ad into the RecyclerView items at `step*(index+1)+index`. Gated by `isAppPurchased || mapNativeAds[index]!=null`.
- **Fixed container** (e.g. CastFragment): ad != null → show `nativeAdsContainer` + `setUpWith(ad)`; null → hide. Destroy if `isDetached`.
- **Onboard** (Intro fragments): `placement=ONBOARD`, inflate `item_native_ads_ob`, `populateUnifiedNativeAdView`, check `isNotValidToShowAds()`/`isAdded` and `destroy()` if invalid.

## 4. App Open Ads (AOA)

```bash
grep -rn "showAppOpenAds\|awaitAOAAvailable" app/src/main/java
grep -rln "object OpenAdsPosition" app/src/main/java | xargs grep -n "const val"   # e.g. FIRST="aoa_first", MAIN="aoa_main"
```
AOA is shown via the **SDK method** `showAppOpenAds(activity, placementName, extraInfo, onDismiss)`. The `extraInfo["position"]` string is the analytics tag and is usually distinct from the placement (e.g. placement `aoa_main` but position `aoa_resume`). The poll-until-ready helper is `awaitAOAAvailable(...)` in `management/AOAExtension.kt` (returns false if the loader is missing or times out).

Two canonical call sites — read both and capture **File:line**, **placement** (`OpenAdsPosition.*`), **position tag** (`extraInfo["position"]`), and the **gate**:

- **Cold start (splash)** — in the splash base, e.g. `BaseLgSplashActivity.showOpenAdsAndFinish()`, position `aoa_cold_start`. The placement is chosen by a helper like `coldStartOpenAdsPlacement()`:
  - returns `null` (skip AOA, just delay → go next) if `isAppPurchased || !BuildOption.SHOW_ADS`.
  - returns `OpenAdsPosition.FIRST` if `RemoteConfigValues.enableFirstAOA() && !willShowOpenAds` (very first launch only).
  - returns `OpenAdsPosition.MAIN` if `isOpenAdColdStart() && willShowOpenAds` (later launches), else `null`.
  - Flow: launch min-delay job + `awaitAOAAvailable(timeout)`, join min-delay, then `showAppOpenAds(onDismiss={goToDestination()})`; if not ready/`status==false` → `goToDestination()`.
- **App resume (foreground)** — in the `Application`'s `onActivityResumed`, position `aoa_resume`, placement `MAIN`. Gate: `mAppIsInBackground && RemoteConfigValues.isOpenAdResume()`, and `activity is AppCompatActivity && activity !is SplashActivity && !isAppPurchased`.

Relevant RC flags to record: `enable_aoa_1st`/`enableFirstAOA()`, `isOpenAdColdStart()`, `isOpenAdResume()`, `splashDelayTime()`, `coldStartTimeout()`; and the `willShowOpenAds` SharedPreference flag (toggled true after first launch).

**Gotcha to flag:** a method literally named `showOpenAdsAndFinish()` inside onboard store fragments (e.g. `StoreInOnboardFragmentApril`) may NOT actually show an AOA — in this codebase it just calls `viewModel.doneOnboardFlow()`, gated by the `IS_OPEN_ADS_VISIBLE` RC flag. Read the body; don't trust the name.

## 5. Reward ads

```bash
grep -rni "reward" app/src/main/java | grep -v EventTrackingObjects   # config, quota, prefs
grep -rn "showRewardedAds\|showRewardAds\|showReward\|RewardedAdCallback\|loadRewardedAd\|setupReward" app/src/main/java   # actual show call
grep -rn "RewardYesEvent()\|RewardNoEvent()\|RewardCloseEvent()" app/src/main/java   # are the reward events actually fired?
```
Reward is often **scaffolded but not wired**. Distinguish *configured* from *actually shown*:
- **Configured** (present in most apps): a `RewardedAds(control, cast, app)` config with `rewardedNumber`, RC `ads_reward_id` / `rewardVideoEnable`, quota consts `REWARDED_CONTROL/CAST/APP`, SharedPreference flags `isReachRewardedControl/Cast/App`, and the `Reward_yes/no/close` `EventInfo` classes.
- **Actually shown** = there is a real `showReward*` SDK call AND the `Reward_*` events are constructed/logged somewhere (not just imported).

⚠️ In the reference app (`android-lgremote`), reward is **configured only**: no `showReward*` call exists, and `RewardYesEvent()/RewardNoEvent()/RewardCloseEvent()` are imported in `utils/Utils.kt` but never constructed/logged. **Report this honestly** — if the second/third greps return no real call sites, state that reward ads are scaffolded/legacy and not currently shown, rather than implying they run. If they DO return hits, capture **File:line**, placement, the unlock action (which quota it refills: control/cast/app), and the yes/no/close logging.

## 6. Direct Store / paywall flow

The Direct Store (DS) is the in-app paywall. The audit answers: **from where is it opened (trigger), which DS screen variant shows, what gates/blocks it, and which events fire**.

```bash
grep -rn "openDirectStore" app/src/main/java                       # all entry points (callers)
grep -rln "fun openDirectStore" app/src/main/java                  # the single definition (usually base/BaseActivity.kt)
grep -rln "object DSFlow" app/src/main/java | xargs grep -n "const val"   # the trigger/source enum
grep -rln "object DirectStoreName\|object.*StoreName" app/src/main/java | xargs grep -n "const val"  # screen-variant names
grep -rn "DSTypeOpened\|DirectStore.*Event()\|setupTracking" app/src/main/java   # DS analytics
```

**Entry point.** A single `BaseActivity.openDirectStore(eventTrackingManager, isOpenAdShowed=false, isAtLaunch=false, buildExtraInfoForDsTracking={}, dsCondition: String)`. The `dsCondition` arg is a **`DSFlow` constant** = the trigger/source. List every caller with its `DSFlow`. Observed flows in the reference app:

| DSFlow const | string | Trigger (where opened from) |
|---|---|---|
| `REACH_LIMIT` | `ReachLimit` | Hết quota control (NumberPad / Remote / RemoteView) |
| `PREMIUM_ICON` | `PremiumIcon` | Bấm icon crown/premium (Remote, Cast, Setting, Other Apps, list toolbars) |
| `GO_PREMIUM_ICON` | `GoPremiumIcon` | Nút "Go Premium" trong Setting |
| `AT_LAUNCH` | `AtLaunch` | Tự mở khi mở app (gated by RC `DS_FIRST_ENABLE`) |
| `PLAY_MUSIC`/`PLAY_VIDEO`/`PLAY_PHOTO` | `PlayMusic`/`PlayVideo`/`PlayPhoto` | Phát media khi chưa mua |
| `OTHER_APP` | `OtherApp` | Mở app trên TV khi hết quota |
| `CONNECTED` | `CONNECTED` | Sau khi kết nối TV (gated by RC `DS_CONNECTION_ENABLE`) |
| `ONBOARD` | `Onboarding` | Trong onboarding store fragment |
| `APP_SHORTCUT` | `AppShortcut` | Mở từ app shortcut |
| `BLACK_FRIDAY` | `BlackFriday` | DS giảm giá / dịp đặc biệt |

**Which screen variant opens** (read the body of `openDirectStore`, in priority order):
1. **Tier-3 country block** — `if (RemoteConfigValues.isTier3CountryMode()) return` → DS never shows in those regions. Record this gate.
2. Always logs `DirectStoreEvent()` (`Direct_store`) on entry.
3. **DS timer / promotion** — if `appPref.dsTimerType` not empty && `isValidTime()` && the configured package is a trial → `DirectStorePromotionActivity`.
4. **Discount** — if `appManager.checkShowDSDiscount()` → loads `STORE_CONFIG_DISCOUNT` skus → `DirectStoreBlackFridayActivity`.
5. **Default** — picks by `RemoteConfigValues.STORE_CONFIG` → `DirectStoreName.DSAug25` → `DirectStoreAug25Activity`, `APRIL` → `DirectStoreAprilActivity` (fallback April). Opened with `startActivityForResult(REQUEST_CODE)`.

Each variant is opened with `intent.setupTracking(isAtLaunch, isAutoShow, flow=dsCondition, extraInfo)` and logs `DSTypeOpened` (`ds_type`) in its own `onCreate` via `getDSType()`.

**Events around the DS** (capture impression→click pairing):
- `Direct_store` — fired on every `openDirectStore` entry.
- Per-flow **impression** events fired by the *caller* right before opening: `DirectStoreControlEvent` (REACH_LIMIT control), `DirectStoreAppEvent` (OTHER_APP), `DirectStoreCastEvent` (cast), `DirectStoreConnectEvent` (CONNECTED), `DirectStoreFirstEvent` (AT_LAUNCH, carries `is_remote_config_loaded`).
- `_click` counterparts (`Direct_store_*_click`) — fired when user taps buy/CTA inside the DS.
- `ds_type` (`DSTypeOpened`) — which DS variant actually rendered.
- Purchase result events live in the subscription group (Weekly/Monthly/Lifetime tiers) — cross-reference §7.

**RC flags to record:** `STORE_CONFIG`, `STORE_CONFIG_DISCOUNT`, `DS_FIRST_ENABLE`, `DS_CONNECTION_ENABLE`, `isTier3CountryMode`, plus the DS-timer prefs (`dsTimerType`, `dsTimerTrialPackage`).

Output a table `DSFlow (trigger)  |  Caller File:line  |  Impression event  |  Screen variant  |  Gate/RC`, plus the Tab-separated block per §8.

## 7. Event tracking (for MKT "which features users use")

```bash
# Primary file is usually management/EventTrackingObjects.kt; also catch events defined elsewhere:
grep -rln ": EventInfo(" app/src/main/java
grep -rln "EventInfo(" app/src/main/java   # fallback if the regex above misses object/data forms
```
Read each file and list every `EventInfo` subclass: its **Firebase key** (the 1st ctor arg) and **params** (map keys beyond the self-key, e.g. `Control_type`, `screen`, `type`, `noti_id`). Also expand enums that feed a param (e.g. `ControlEventAction` → the list of remote buttons).

**Group by feature** so MKT can read it. Typical groups in these apps:
- Connection, Control (remote), Cast media (photo/video/music clickthrough + successful_cast), Screen navigation/shortcut, Quota, Direct Store / paywall (impression + `_click` pairs), Purchase/subscription tiers, Reward ad, Rating, Lifecycle/Retention, Campaign notifications (e.g. `worldcup_noti_*`).

Call out the **core feature-usage events** explicitly (these answer "which feature users use"):
`Control_action` (per-button via `Control_type`), `*_successful_cast`, `Successfull_connection`, `app_screen_view` (per `screen`).

If asked where each event actually fires (not just defined), trace with:
```bash
grep -rn "logEvent(.*EventName\|EventName()" app/src/main/java
```

## 8. Output format

For each section give a short **summary table** (markdown) AND a **Tab-separated block** in a fenced code block for spreadsheet paste. Excel/Sheets split on Tab automatically. Columns:

- Ads sections: `Loại ad  |  File:line  |  Position/eventType  |  Show gate / trigger`
- Events section: `Nhóm feature  |  Event key (Firebase)  |  Param  |  Ý nghĩa / User làm gì`

Use real TAB characters between columns (not spaces). Leave a param cell empty (two adjacent tabs) when there is none. If the user prefers a file, offer to write a `.csv` (comma-separated) they can open directly.

Always note any call sites you inferred by pattern vs. read directly, and offer to verify each individually.

## 9. Adapting to a different app

- No `showInterstitialAd` wrapper → grep the SDK method `showInterstitialAds` directly and read its `placementName`/`extraInfo` args at each site.
- Different manager class → replace `OptimizedAdsManagerV2` in greps with the actual type (find via `grep -rn "AdsManager" app/src/main/java | head`).
- AOA method named differently → grep `OpenAd`, `AppOpen`, `showAppOpenAds`, `open` format placements; also check the `Application`'s `onActivityResumed` and the splash activity for the resume/cold-start gates.
- Reward present but the greps in §5 find no real show call → say so explicitly (scaffolded/legacy), don't infer it runs.
- DS entry named differently → grep `openDirectStore`, `startActivityForResult` to DS activities, or the paywall activity names directly; the trigger enum may be called `DSFlow`, `StoreFlow`, or passed as a raw string `flow`/`source`.
- Events not using `EventInfo` → grep the analytics entry point instead (`logEvent(`, `logEventTracking(`, `firebaseAnalytics.logEvent(`, `Bundle()`); group by the first string arg (event name).
- Always run the detection grep in §0 first and adjust target names before the full sweep.
