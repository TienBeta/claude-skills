# Checks specific to `co.vulcanlabs.library` apps

Every app on this base library overrides the same handful of `BaseApplication` methods and ships the
same shaped config files. Those overrides are per-app, they fail silently, and no generic Android
audit looks at them. Run these first — they are the cheapest findings in the whole audit and they
repeat across the portfolio.

---

## 1. `getPublicKeyOfGoogle()` — purchase verification

```
grep -rn "getPublicKeyOfGoogle" app/src/main/java
```

An empty string means **purchase signatures are never checked**. This is not an inference; it is
what the bytecode does. In `common.staging`, `BillingClientManager.verifyPurchaseV1` opens with:

```
getBASE_64_ENCODED_PUBLIC_KEY()
  .length()
  ifne  22        <- non-empty: carry on to the real check
  iconst_1        <- empty: push true
  ...
  ireturn         <- return true
```

So with `""` every purchase payload is accepted without checking Play's RSA signature, and a forged
or replayed purchase unlocks premium on a modified device.

Verify it yourself rather than trusting this note — the library moves:

```
AAR=$(find ~/.gradle/caches/modules-2/files-2.1/co.vulcanlabs/common.staging -name '*.aar' | head -1)
d=$(mktemp -d); unzip -qo "$AAR" -d "$d"; unzip -qo "$d/classes.jar" -d "$d/cls"
javap -c -p "$(find "$d/cls" -name BillingClientManager.class)" \
  | sed -n '/verifyPurchaseV1/,/^  [a-z]/p'
```

The fix needs the licensing key from Play Console (Monetisation setup → Licensing). If the app is
not on Play yet, that is the answer to report; do not invent a key.

## 2. `event_metadata.json` — the AppsFlyer dev key

```
for f in app/src/*/assets/event_metadata.json; do echo "-- $f"; cat "$f"; done
```

`"token"` is passed straight into `AppsFlyerEventManager.init(context, keyAppsFlyer, isDebug)`. A
placeholder (`xxx`, `TODO`, empty) in the **production** flavor means attribution is not working in
the shipped build. Also check `isDebug` is `false` there.

Missing the file entirely is a crash, not a warning: `BaseApplication` throws
`Missing EVENT_TRACKING_DATA`. That makes a mis-named flavor source set (`stagging/` for a `staging`
flavor) a startup crash that only the mis-named flavor shows — worth checking the directory names
against `productFlavors` in `app/build.gradle.kts`.

## 3. `BuildOption` — which switches survive into release

```
cat app/src/main/java/**/management/BuildOption.kt
```

Anything that is a developer overlay must be `BuildConfig.DEBUG`, not a hardcoded `true`:

| flag | expected |
|---|---|
| `SHOW_AD_INSPECTOR` | `BuildConfig.DEBUG` — Google's Ad Inspector is a developer overlay |
| `TESTING_ADS` | `BuildConfig.DEBUG` — otherwise the release serves test ads and earns nothing |
| `APPLY_TEST_VERSION` | `BuildConfig.DEBUG` |
| `LOG_EVENT_TRACKING` | judgement call: `true` in release logs analytics to logcat. Harmless (no other app can read it) but it is noise in bug reports. Report it; do not change it without asking — the sibling apps share the convention. |

## 4. AppsFlyer's injected backup rules

The AppsFlyer SDK injects `android:fullBackupContent` and `android:dataExtractionRules` into the
merged manifest. They exclude **only AppsFlyer's own** prefs and purchase db. An app with no rules of
its own therefore looks configured while having chosen nothing:

```
grep -oE 'android:(fullBackupContent|dataExtractionRules)="[^"]*"' <merged manifest>
```

If the value is `@xml/appsflyer_*`, the app has never decided what to back up. See
`android-hardening.md` for what to do about it.

## 5. The GMA Next-Gen exclusions

`app/build.gradle.kts` must carry:

```kotlin
configurations.configureEach {
    exclude(group = "com.google.android.gms", module = "play-services-ads")
    exclude(group = "com.google.android.gms", module = "play-services-ads-lite")
}
```

Every mediation adapter still declares the legacy `play-services-ads`, which ships the same
`com.google.android.gms.ads.mediation.*` SPI as the next-gen SDK. Without the exclusions that is
duplicate symbols. This is prescribed by the next-gen mediation guide, not an optimisation — flag
its absence rather than treating it as tidy-up.

Also confirm `proguard-rules.pro` keeps the adapters. They are instantiated reflectively from the
AdMob waterfall, so R8 renaming them breaks a network **silently, in release only**.

## 6. The dependency chain worth knowing about

`common.staging` pulls `google-api-services-androidpublisher` — a *server-side* Play Developer API
client — into the app, dragging in `google-api-client`, `google-oauth-client`, `google-http-client`,
Apache HttpClient and `jackson-core 2.1.3`. Expect OSV hits on `google-oauth-client` and
`jackson-core`, and a lint `TrustAllX509TrustManager` on `google-http-client`.

Before reporting any of it, check whether R8 strips it:

```
apkanalyzer dex packages --defined-only <release apk> | grep -E '^C.*(com\.google\.api\.client|jackson)'
```

On Game Booster only `GoogleUtils` survived — 331 bytes — so the correct report was "accepted, does
not execute", not "vulnerable dependency". Raise the dependency itself with the library vendor.

## 7. Native ad implementation — the shadowing trap

`NativeAdView` has its own `mediaView` property. Inside `NativeAdView(context).apply { ... }` the
name `mediaView` resolves to *that* — null for the whole block — not to a property of the enclosing
class. On Game Booster this silently made `if (mediaView != null)` dead code: the MEDIUM template
rendered the SMALL layout and registered no media view at all. It compiles, it runs, nothing logs.

Grep any `apply {}` on an SDK type for names that also exist on the receiver:

```
grep -rn -A20 "NativeAdView(.*).apply" app/src/main/java
```

The general rule: inside `apply`/`run`/`with` on an SDK type, a bare name is a coin flip. This is a
bug class, not a one-off — check it wherever the app configures an SDK view this way.
