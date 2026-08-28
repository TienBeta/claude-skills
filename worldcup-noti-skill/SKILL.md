---
name: worldcup-noti-skill
description: Use this skill when the user asks to add the "World Cup" (or similar campaign / re-engagement) local daily-reminder notifications into an Android project — N approximate windows per day, random message from a pool, Remote-Config driven, WorkManager heartbeat, fired/clicked analytics, skip-active-users. Built for vulcanlabs-style apps (co.vulcanlabs.library base lib, RemoteConfigValues + MyPair, BaseEventTrackingManager, Hilt) but adaptable. Copies templated Kotlin files, wires Remote Config + Application + entry activity, adds unit tests, and reports the manual steps (Firebase RC keys, notification icon) the user must finish.
version: 0.1.0
---

# Add World Cup reminder notifications to an Android app

## What this skill does

Drops a fully client-side **local daily-reminder** feature into an Android app:

- A WorkManager **PeriodicWork heartbeat** (~30 min) fires up to **4 approximate windows/day**.
- Each fire picks **one random message** from a pool (repeats allowed).
- Windows, grace, message pool, and an **on/off flag** come from **Firebase Remote Config**, with a bundled default.
- **Skips users who are already active** (in the app now, or within the last 60 min) — which also collapses any Doze-deferred backlog into a no-op on app open (no notification burst).
- Tap **opens the app**; logs `worldcup_noti_fired` + `worldcup_noti_clicked` to analytics.
- No backend, no FCM, no exact alarms. Reboot-safe via WorkManager's own persistence.

Reference implementation + design doc live in `android-lgremote` (`co.vulcanlabs.lgremote.worldcup` + `docs/worldcup-notifications.md`).

## Assumptions / when it fits cleanly

This skill targets **vulcanlabs-style** apps, which provide:
- `co.vulcanlabs.library` base lib (`BaseEventTrackingManager`, `EventInfo`, `handleExecption`, `MyPair`).
- A `RemoteConfigValues` object using `MyPair<String, Any>` + a `getRemoteConfigList()` registered in the `Application`, plus a `remoteConfigFetched(...)` override.
- **Hilt** DI, an `@HiltAndroidApp` Application, and a launcher/splash entry Activity.
- `androidx.work:work-runtime-ktx` and Firebase Analytics already on the classpath.

If any of these are missing, the skill still works but you MUST apply the swaps in [§7 Adapting to a non-vulcanlabs app](#7-adapting-to-a-non-vulcanlabs-app). Detect first; don't assume.

## 1. Inputs to collect / detect

Before writing anything, determine (prefer reading the repo over asking):

1. **`TARGET_REPO`** — absolute path to the destination project. Default to the current working dir.
2. **`APP_MODULE`** — app module name (usually `app`). Verify `TARGET_REPO/$APP_MODULE/build.gradle(.kts)` exists.
3. **`PKG`** — app package / `namespace` from `$APP_MODULE/build.gradle` (e.g. `co.vulcanlabs.someapp`).
4. **`SRC_ROOT`** — the Kotlin source root for `PKG`, e.g. `$APP_MODULE/src/main/java/<PKG-as-path>`.
5. **`ENTRY_ACTIVITY_FQCN`** — the launcher/splash Activity that a tap should open (find the `LAUNCHER` activity in the manifest, e.g. `…views.splash.SplashActivity`). Derive `ENTRY_ACTIVITY_SIMPLE` = its class name.
6. **`NOTI_ICON`** — a small notification icon resource. Prefer an existing `R.drawable.ic_notification`; else fall back to `R.mipmap.ic_launcher` and warn.
7. **`RC_VALUES_FQCN`** — the host's `RemoteConfigValues` object (grep for `getRemoteConfigList`). Usually `$PKG.management.RemoteConfigValues`.
8. **`APPLICATION_FQCN`** — the `@HiltAndroidApp` Application class.
9. **`TEST_ROOT`** — `$APP_MODULE/src/test/java/<PKG-as-path>` (create if missing).

Verify before proceeding:
- `$SRC_ROOT/worldcup` does **not** already exist (if it does, stop and ask whether to overwrite).
- The repo is vulcanlabs-style (grep for `co.vulcanlabs.library`); if not, tell the user §7 applies and confirm.

If the project uses Kotlin DSL (`.kts`) Gradle, adapt snippets accordingly.

## 2. Copy the feature files (templated)

Templates live next to this skill in `templates/`. For each, copy into `$SRC_ROOT/worldcup/` and replace placeholders:

| Placeholder | Replace with |
|---|---|
| `__PKG__` | `PKG` |
| `__ENTRY_ACTIVITY_FQCN__` | `ENTRY_ACTIVITY_FQCN` (an `import` line) |
| `__ENTRY_ACTIVITY_SIMPLE__` | `ENTRY_ACTIVITY_SIMPLE` |
| `__NOTI_ICON__` | `NOTI_ICON` (e.g. `R.drawable.ic_notification`) |

Files → destination:

```
templates/WorldCupNotiConfig.kt        -> $SRC_ROOT/worldcup/WorldCupNotiConfig.kt
templates/WorldCupMessagePicker.kt     -> $SRC_ROOT/worldcup/WorldCupMessagePicker.kt
templates/WorldCupWindowResolver.kt    -> $SRC_ROOT/worldcup/WorldCupWindowResolver.kt
templates/WorldCupNotiState.kt         -> $SRC_ROOT/worldcup/WorldCupNotiState.kt
templates/WorldCupNotiEvents.kt        -> $SRC_ROOT/worldcup/WorldCupNotiEvents.kt
templates/WorldCupNotificationFactory.kt -> $SRC_ROOT/worldcup/WorldCupNotificationFactory.kt
templates/WorldCupNotiWorker.kt        -> $SRC_ROOT/worldcup/WorldCupNotiWorker.kt
templates/WorldCupNotiScheduler.kt     -> $SRC_ROOT/worldcup/WorldCupNotiScheduler.kt
templates/strings_worldcup.xml         -> $APP_MODULE/src/main/res/values/strings_worldcup.xml
templates/WorldCupWindowResolverTest.kt -> $TEST_ROOT/worldcup/WorldCupWindowResolverTest.kt
templates/WorldCupMessagePickerTest.kt  -> $TEST_ROOT/worldcup/WorldCupMessagePickerTest.kt
```

> All feature classes live in one package `__PKG__.worldcup` (incl. the config model), so only `__PKG__` matters for them. The factory is the only file needing the entry-activity + icon placeholders.

After copying, **grep for any remaining `__…__`** and fail loudly if found.

## 3. Wire Remote Config

Add the two keys + parsers to the host `RemoteConfigValues` object (`RC_VALUES_FQCN`). Imports to ensure at top:

```kotlin
import __PKG__.worldcup.WorldCupNotiConfig
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import co.vulcanlabs.library.extension.convert
import co.vulcanlabs.library.extension.handleExecption
import co.vulcanlabs.library.objects.MyPair
```

Inside the object:

```kotlin
val WORLD_CUP_NOTI_ENABLE = MyPair<String, Any>("worldcup_noti_enable", false)

// JSON: { graceMinutes, windows:["HH:mm"], messages:[{id,title,body}] }. Default = bundled fallback.
val WORLD_CUP_NOTI_CONFIG = MyPair<String, Any>(
    "worldcup_noti_config",
    Gson().toJson(WorldCupNotiConfig.default())
)

fun isWorldCupNotiEnabled(): Boolean = try {
    WORLD_CUP_NOTI_ENABLE.second.convert()
} catch (e: Exception) { handleExecption(e); false }

fun getWorldCupNotiConfig(): WorldCupNotiConfig = try {
    Gson().fromJson(
        WORLD_CUP_NOTI_CONFIG.second.convert<String>(),
        object : TypeToken<WorldCupNotiConfig>() {}.type
    ) ?: WorldCupNotiConfig.default()
} catch (e: Exception) { handleExecption(e); WorldCupNotiConfig.default() }
```

Then **register both keys** in the `getRemoteConfigList()` list (in the Application) so the base lib fetches them:

```kotlin
RemoteConfigValues.WORLD_CUP_NOTI_ENABLE,
RemoteConfigValues.WORLD_CUP_NOTI_CONFIG,
```

## 4. Wire the Application class

In `APPLICATION_FQCN`:

**Imports:**
```kotlin
import __PKG__.worldcup.WorldCupNotiScheduler
import __PKG__.worldcup.WorldCupNotiState
```

**Field:**
```kotlin
// Foreground tracking for World Cup reminders: used to skip notifying active users.
private val worldCupNotiState by lazy { WorldCupNotiState(this) }
```

**At the end of `remoteConfigFetched(...)`** (the hook the base lib calls after each fetch):
```kotlin
// World Cup reminders: enqueue/cancel the heartbeat to match the latest RC flag (idempotent).
WorldCupNotiScheduler.sync(this, RemoteConfigValues.isWorldCupNotiEnabled())
```

**Foreground tracking** — the app must implement `Application.ActivityLifecycleCallbacks`
(vulcanlabs apps already do). On entering / leaving foreground:
```kotlin
// onActivityStarted, when the first activity starts (entering foreground):
worldCupNotiState.setForeground(active = true)

// onActivityStopped, when the last activity stops (leaving foreground):
worldCupNotiState.setForeground(active = false)
```
If the app has no foreground/background detection, add `ProcessLifecycleOwner` observation instead and call `setForeground(...)` the same way (requires `androidx.lifecycle:lifecycle-process`).

**Also reset the flag in `Application.onCreate()`** — a fresh process has no foreground activity yet, so this clears any stale `true` left by an abnormal termination (otherwise a background-only process could read a stuck `appInForeground=true` and suppress reminders forever):
```kotlin
worldCupNotiState.setForeground(active = false)
```

## 5. Wire click tracking in the entry activity

In `ENTRY_ACTIVITY_FQCN` (the activity the tap opens):

```kotlin
// imports
import __PKG__.worldcup.WorldCupNotiClickedEvent
import __PKG__.worldcup.WorldCupNotificationFactory
import co.vulcanlabs.library.managers.BaseEventTrackingManager

// field (only if the activity doesn't already have an injected tracker)
@Inject lateinit var eventTrackingManager: BaseEventTrackingManager

// call from onCreate(), after super.onCreate(...)
logWorldCupClickIfNeeded()

// Logged here because a World Cup reminder opens the app via this entry activity.
private fun logWorldCupClickIfNeeded() {
    if (intent?.getBooleanExtra(WorldCupNotificationFactory.EXTRA_FROM_WORLDCUP, false) != true) return
    val notiId = intent.getIntExtra(WorldCupNotificationFactory.EXTRA_NOTI_ID, 0)
    eventTrackingManager.logEvent(WorldCupNotiClickedEvent(notiId))
    // Consume so a recreation with the same intent doesn't double-log.
    intent.removeExtra(WorldCupNotificationFactory.EXTRA_FROM_WORLDCUP)
    intent.removeExtra(WorldCupNotificationFactory.EXTRA_NOTI_ID)
}
```

## 6. Verify

- Compile: `./gradlew :$APP_MODULE:compile<Variant>Kotlin` (pick the project's dev/debug variant).
- Run the unit tests: `./gradlew :$APP_MODULE:test<Variant>UnitTest --tests "__PKG__.worldcup.*"`.
- Grep that no `__…__` placeholder survives anywhere under `worldcup/`.

## 7. Adapting to a non-vulcanlabs app

If the repo is **not** vulcanlabs-style, swap these before compiling (each template marks the spot with a `NON-VULCAN:` comment):

- **`handleExecption(e)`** (worker) → your crash logger or `e.printStackTrace()`.
- **`BaseEventTrackingManager`** (worker `Deps`, entry activity) → your analytics manager type, exposed as a Hilt `@Singleton`; the worker pulls it via `EntryPointAccessors`.
- **`EventInfo`** (`WorldCupNotiEvents.kt`) → your analytics event base, or replace both event classes with direct `FirebaseAnalytics.logEvent("worldcup_noti_fired"){ ... }` calls.
- **`RemoteConfigValues` + `MyPair`** → your config source. The worker only needs `isWorldCupNotiEnabled(): Boolean` and `getWorldCupNotiConfig(): WorldCupNotiConfig`; implement them however you read config (FirebaseRemoteConfig directly, BuildConfig, etc.). The bundled `WorldCupNotiConfig.default()` is the offline fallback.
- **No Hilt** → drop the `@HiltWorker`-free EntryPoint and instead read the analytics singleton from your own provider, or pass nothing and log via a static.
- **`remoteConfigFetched` hook absent** → call `WorldCupNotiScheduler.sync(context, enabled)` once on app start (e.g. in `Application.onCreate()` after your config is ready).

## 8. Manual steps to report (don't automate)

Print this checklist; these need human choices / console access:

1. **Firebase Remote Config** — create `worldcup_noti_enable` (Boolean) and `worldcup_noti_config` (JSON). Leave the flag `false` to ship dark; flip to `true` to launch. Replace placeholder copy / windows in the JSON, or rely on the bundled `default()`.
2. **`POST_NOTIFICATIONS` permission** — required on Android 13+. vulcanlabs apps inherit it from the library's merged manifest; otherwise add `<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>` and ensure the app requests it at runtime somewhere.
3. **Notification icon** — confirm `NOTI_ICON` is a proper small/status-bar icon (monochrome). `ic_launcher` works but looks wrong in the status bar.
4. **Channel name / importance** — defaults to "World Cup Reminders" / `IMPORTANCE_HIGH`. Adjust `strings_worldcup.xml` / `WorldCupNotificationFactory.ensureChannel()` if needed.
5. **Localization** — content is English-only by design. If you need other locales, either localize the RC JSON yourself or move copy into per-locale string resources.
6. **Tuning** — heartbeat interval (`WorldCupNotiScheduler.INTERVAL_MINUTES`), active-user suppression (`WorldCupNotiWorker.ACTIVE_SUPPRESS_MINUTES`), default windows/grace/messages (`WorldCupNotiConfig.default()`).

## 9. Don't do

- Don't run `git add` / `git commit` — leave changes unstaged for the user to review.
- Don't enable the feature by default — the RC flag default is `false`; keep it that way.
- Don't add Hilt / WorkManager / Firebase to a project that lacks them silently — flag missing prerequisites and stop.
- Don't introduce exact `AlarmManager` alarms, foreground services, or FCM — the design is deliberately best-effort client-side (Doze / OEM kill / force-stop losses are accepted).
- Don't leave `__…__` placeholders anywhere.

## 10. Output format

When done, summarize like:

```
Added worldcup/ feature → <SRC_ROOT>/worldcup (8 files) + 2 unit tests
Patched: RemoteConfigValues (2 keys), <Application> (sync + foreground), <EntryActivity> (click log)
Added: res/values/strings_worldcup.xml
Build: compile + worldcup unit tests PASS

Manual steps:
1. Firebase RC: worldcup_noti_enable / worldcup_noti_config
2. ...
```

Keep it short — confirm what changed, not a re-explanation of the feature (point to `docs/worldcup-notifications.md` in the reference repo for depth).
