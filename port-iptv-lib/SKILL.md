---
name: port-iptv-lib
description: Use this skill when the user asks to port, copy, integrate, or "bring" the iptv-lib Android module from the android-universal-remote repo into another Android project. Handles copying the library module, wiring it into Gradle, dropping in the host-side glue activity, and patching the manifest. Reports remaining manual steps (Hilt init, ad/billing decoupling) the user must finish.
version: 0.1.0
---

# Port `:iptv-lib` to another Android project

## What this skill does

Automates the mechanical parts of porting the `iptv-lib` Gradle module out of `android-universal-remote` into a new host app, and reports the parts that need human judgement.

The library is documented in `android-universal-remote/README_IPTV.md`. The current host-side glue lives at `app/src/main/java/ai/metaverselabs/universalremoteandroid/iptv/`.

## Inputs to collect from the user

Before touching any files, confirm:

1. **`SOURCE_REPO`** — absolute path to the `android-universal-remote` checkout. Default to `/Users/admin/Documents/TienBetaGithub/android-universal-remote` if the user is in that repo; otherwise ask.
2. **`TARGET_REPO`** — absolute path to the destination Android project.
3. **`TARGET_APP_MODULE`** — name of the destination app module (usually `app`).
4. **`TARGET_APP_PACKAGE`** — destination app's package id (the `namespace` in its `app/build.gradle`). Find it by reading the target's `app/build.gradle` instead of asking, if possible.

Verify before proceeding:
- `TARGET_REPO/settings.gradle` (or `settings.gradle.kts`) exists.
- `TARGET_REPO/$TARGET_APP_MODULE/build.gradle` (or `.kts`) exists.
- `TARGET_REPO/iptv-lib` does **not** already exist. If it does, stop and ask the user whether to overwrite.

If the target uses Kotlin DSL (`.kts`), adapt all snippets below to Kotlin DSL syntax.

## Steps

### 1. Copy the library module

```bash
cp -R "$SOURCE_REPO/iptv-lib" "$TARGET_REPO/iptv-lib"
rm -rf "$TARGET_REPO/iptv-lib/build"
```

Do **not** copy the `build/` output.

### 2. Wire it into Gradle

**`TARGET_REPO/settings.gradle`** — append `':iptv-lib'` to the `include` line. Example transformation:

```
include ':app'
```
→
```
include ':app', ':iptv-lib'
```

**`TARGET_REPO/$TARGET_APP_MODULE/build.gradle`** — inside the `dependencies { ... }` block, add:

```groovy
implementation project(':iptv-lib')

// ExoPlayer (Media3) — keep in sync with iptv-lib
implementation "androidx.media3:media3-exoplayer:1.2.1"
implementation "androidx.media3:media3-exoplayer-hls:1.2.1"
implementation "androidx.media3:media3-ui:1.2.1"
```

Also verify the host app `build.gradle` already has these plugins; if any are missing, add them and warn the user:
- `kotlin-kapt`
- `dagger.hilt.android.plugin`
- `androidx.navigation.safeargs.kotlin`

And these dependencies (Hilt + Navigation are required for the lib to compose):
- `com.google.dagger:hilt-android` (+ `hilt-android-compiler` via kapt)
- `androidx.navigation:navigation-fragment-ktx`

If Hilt is absent, do **not** silently add it — stop and tell the user that the host app must be Hilt-enabled (it's a structural change that affects their Application class).

### 3. Drop in the host-side glue

Create `TARGET_REPO/$TARGET_APP_MODULE/src/main/java/<targetPackagePath>/iptv/` and write three files there. Use the originals at `$SOURCE_REPO/app/src/main/java/ai/metaverselabs/universalremoteandroid/iptv/` as the templates, but rewrite them as follows.

#### 3a. `IPTVActivity.kt` (templated)

Start from `IPTVActivity.kt` in the source repo and strip the current app's coupling:

- Change `package` to `<TARGET_APP_PACKAGE>.iptv`.
- Change `import ai.metaverselabs.universalremoteandroid.databinding.ActivityIptvBinding` to `<TARGET_APP_PACKAGE>.databinding.ActivityIptvBinding`.
- Remove imports + `@Inject` fields for `AdMediatorManager`, `BillingClientManager`, `BannerKey`, `BannerExtraTrackingInfo`, `BannerAdCallback`, `RemoteConfigValues`, `defaultEmpty`.
- Replace the `setBannerContainerCallback { ... }` body with a TODO stub:
  ```kotlin
  IPTVManager.setBannerContainerCallback { _, container ->
      container.removeAllViews()
      // TODO: wire your banner-ad system here (was AdMediatorManager in source app)
  }
  ```
- Replace `RemoteConfigValues.enableIPTVCountries()` with a hardcoded `true` and a comment:
  ```kotlin
  // TODO: swap for your remote-config flag. true => start on iptvHomeFragment.
  val enableCountries = true
  if (enableCountries) {
      navGraph.setStartDestination(R.id.iptvHomeFragment)
  } else {
      navGraph.setStartDestination(R.id.allPlaylistsFragment)
  }
  ```
- Replace any `.defaultEmpty()` extension with `.orEmpty()` (stdlib).
- Keep `@AndroidEntryPoint`, `createIntent`, `createIntentForSearch`, `getStreamData`, the nav setup, and the back-press handler.

#### 3b. `<TargetApp>AnalyticsTracker.kt` (templated)

Write a minimal `AnalyticsTracker` implementation:

```kotlin
package <TARGET_APP_PACKAGE>.iptv

import ai.metaverselabs.iptv.analytics.AnalyticsEvent
import ai.metaverselabs.iptv.analytics.AnalyticsTracker

class IPTVAnalyticsTracker : AnalyticsTracker {
    override fun track(event: AnalyticsEvent) {
        // TODO: forward `event.name` and `event.params` to your analytics SDK
        // (Firebase, Mixpanel, etc.). Source app truncated string params to 100
        // chars for Firebase — apply the same if you target Firebase.
    }
}
```

#### 3c. `activity_iptv.xml`

Copy `$SOURCE_REPO/app/src/main/res/layout/activity_iptv.xml` into `TARGET_REPO/$TARGET_APP_MODULE/src/main/res/layout/activity_iptv.xml` unchanged.

### 4. Register the activity in `AndroidManifest.xml`

Edit `TARGET_REPO/$TARGET_APP_MODULE/src/main/AndroidManifest.xml` and add inside `<application>`:

```xml
<activity
    android:name="<TARGET_APP_PACKAGE>.iptv.IPTVActivity"
    android:exported="false"
    android:screenOrientation="portrait" />
```

Do not add INTERNET or ACCESS_NETWORK_STATE — they merge in from `iptv-lib`'s manifest.

### 5. Report remaining manual TODOs

After the edits, print a checklist for the user. Do **not** attempt these automatically — they require choices only the user can make:

1. **`@HiltAndroidApp` Application class** — if the target app doesn't have one, the user must create it. The library will fail at runtime otherwise.
2. **Initialize the module in `Application.onCreate()`**:
   ```kotlin
   IPTVManager.initialize(
       context = this,
       analyticsTracker = IPTVAnalyticsTracker(),
       preFetchData = false   // or your remote-config flag
   )
   // Optional, only if you want "last casted" labels:
   // IPTVManager.setChannelInfoProvider { yourPrefs.lastCastedName }
   ```
3. **Banner ads** — fill in the TODO inside `IPTVActivity.setBannerContainerCallback`, or leave the container empty.
4. **Purchase / paywall gate** — the original activity skipped ads for paid users via `BillingClientManager.isAppPurchased`. Re-add an equivalent if applicable.
5. **Remote config flag** — replace the hardcoded `enableCountries = true` with the real flag.
6. **WorkManager** — if the host app uses a custom `Configuration.Provider`, make sure `HiltWorkerFactory` is wired before passing `preFetchData = true`.
7. **Timber** — the lib logs via Timber; plant a `Timber.DebugTree()` in the new Application or expect silent logs.
8. **Launch from anywhere**:
   ```kotlin
   startActivity(IPTVActivity.createIntent(context))
   ```
9. **Build + run** the target app once to verify the merged manifest, Hilt graph, and Room schema compile cleanly.

### 6. Don't do

- Don't run `git add` / `git commit` in the target repo. Leave the changes unstaged so the user can review.
- Don't delete anything in `$SOURCE_REPO`.
- Don't modify the copied `iptv-lib/` source — it's meant to be drop-in. If something inside the lib references the source app, surface it as a TODO instead of silently editing.
- Don't add Hilt to the host app implicitly — flag it as a prerequisite the user must confirm.

## Output format

When done, summarize in this shape:

```
Copied iptv-lib → <TARGET_REPO>/iptv-lib
Patched: settings.gradle, app/build.gradle, AndroidManifest.xml
Generated: IPTVActivity.kt, IPTVAnalyticsTracker.kt, activity_iptv.xml

Remaining manual steps:
1. ...
2. ...
```

Keep it short — the user wants confirmation of what was changed, not a re-explanation of the module.
