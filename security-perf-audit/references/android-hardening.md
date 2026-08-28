# Manifest, release and Play-policy checks

Run `scripts/manifest_audit.py` against the **merged** manifest first — the app's own
`AndroidManifest.xml` says nothing about what ten mediation adapters injected, and that is most of
what a Play reviewer sees.

```
./gradlew :app:processProductionReleaseMainManifest
python3 scripts/manifest_audit.py \
  app/build/intermediates/merged_manifest/productionRelease/*/AndroidManifest.xml \
  app/build/outputs/logs/manifest-merger-production-release-report.txt
```

---

## Backup

`allowBackup` defaults to `true`, and with no rules the **whole data directory** travels to the
cloud and to a new device. That directory is mostly install identity, not user data. List it on a
device that has run the app:

```
adb shell run-as <pkg> ls shared_prefs databases files/datastore
```

What you will typically find, and why it must not be restored:

| file | why |
|---|---|
| `com.google.android.gms.appid.xml` | Firebase installation id — two installs claim one identity |
| `paid_storage_sp.xml` | GMA paid v1/v2 ids |
| `com.google.firebase.crashlytics.xml` | Crashlytics install id |
| `com.google.android.gms.measurement.prefs.xml` | Analytics client id |
| `appsflyer-data.xml` | attribution identity (AppsFlyer's own rules already exclude this) |
| anything holding a **device snapshot** | values read from the old phone: brightness, volume, DND |

Prefer **include-only** rules over a list of exclusions: exclusions need maintenance every time an
SDK is added, includes do not. Two files, because the two eras are separate attributes:

```xml
<!-- res/xml/backup_rules.xml — API 30 and below -->
<full-backup-content>
    <include domain="database" path="app.db" />
    <include domain="database" path="app.db-wal" />   <!-- Room runs WAL; without this a restore
                                                            can miss everything since the last
                                                            checkpoint -->
    <include domain="database" path="app.db-shm" />
    <include domain="file" path="datastore/settings.preferences_pb" />
</full-backup-content>
```

`res/xml/data_extraction_rules.xml` repeats the same `<include>` set inside both `<cloud-backup>`
and `<device-transfer>`. Wire both up in `<application>`, and note that AppsFlyer already declares
these attributes, so the merge needs:

```xml
android:fullBackupContent="@xml/backup_rules"
android:dataExtractionRules="@xml/data_extraction_rules"
tools:replace="android:fullBackupContent,android:dataExtractionRules"
```

Replacing the SDK's rules is safe here: with include-only semantics nothing is backed up unless
listed, so its exclusions are subsumed.

## Package visibility

`QUERY_ALL_PACKAGES` is restricted by Play to antivirus, file managers, browsers and launchers.
Anything else is a review blocker. Check what the app actually reads:

```
grep -rn "getInstalledApplications\|getInstalledPackages\|queryIntentActivities\|getLaunchIntentForPackage" \
  app/src/main/java
```

If every call resolves or filters on a launcher activity — the usual case for "list the user's
apps" features — a `<queries>` element grants exactly that and the permission can go:

```xml
<queries>
    <intent>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
    </intent>
</queries>
```

Two follow-ups after removing it. Lint raises `QueryPermissionsNeeded` on any surviving
`getInstalledApplications` — that call now returns only visible packages, so rewrite it as a
`queryIntentActivities` on the launcher intent rather than suppressing the warning. And verify on
a device rather than reasoning about it:

```
# ground truth: launcher packages that survive the app's own system-app filter
adb shell 'for p in $(cmd package query-activities --brief \
    -a android.intent.action.MAIN -c android.intent.category.LAUNCHER --user 0 \
    | grep / | cut -d/ -f1 | sed "s/^ *//" | sort -u); do
  dumpsys package $p | grep -m1 "flags=\[" | grep -q SYSTEM || echo "$p"
done'
```

then compare against what the app's list screen shows.

## Exported components

Everything `exported="true"` without a `permission` is reachable by any app on the device. For each
one ask what an attacker-controlled intent can do:

- **Launcher activity reading extras.** If it navigates on an incoming extra, an unknown value must
  not crash it and a known one must not be reachable from outside. Allowlist the accepted values:
  ```kotlin
  private fun Intent.takeRoute(): String? =
      getStringExtra(EXTRA_START_ROUTE)
          ?.also { removeExtra(EXTRA_START_ROUTE) }
          ?.takeIf { it in START_ROUTES }
  ```
- **AppWidget receivers.** `APPWIDGET_UPDATE` is a protected broadcast, so exported is fine.
- **SDK components** (Facebook `CustomTabActivity`, WorkManager, `ProfileInstallReceiver`) are not
  yours to change; note them and move on.

## PendingIntent mutability

```
grep -rn "PendingIntent.get\|FLAG_MUTABLE\|FLAG_IMMUTABLE" app/src/main/java
```

`FLAG_MUTABLE` is only acceptable when the platform must fill in an extra — the widget-pin
`successCallback` filling `EXTRA_APPWIDGET_ID` is the canonical case — **and** the intent names an
explicit in-app component, so nothing outside can redirect it. Mutable plus implicit is the bug.

## Release build

Confirm from the merged release manifest and `app/build.gradle.kts`:

- `isMinifyEnabled = true`, `debuggable` absent from the release manifest.
- No `usesCleartextTraffic="true"` and no `networkSecurityConfig` weakening TLS. Absent is correct
  at `targetSdk >= 28`.
- Signing credentials read from `local.properties` or the environment, never literals in the build
  file. Check `fastlane/` and CI config for committed tokens — a `firebase login:ci` refresh token
  is a live credential, unlike a keystore password some teams commit deliberately. Ask which it is
  before reporting it as a finding.
- App-side logging is error-level or behind `BuildConfig.DEBUG`:
  ```
  grep -rn "Log\.\|println(" app/src/main/java
  ```

`isShrinkResources` is usually not worth it on an ads-heavy app — measure before recommending it.
On Game Booster it saved 26 KB of 58 MB against a real risk of stripping something an adapter
reflects into.

## Data safety and Play declarations

Collect for the form, from the merged permission list:

- `com.google.android.gms.permission.AD_ID` → advertising ID is collected.
- `READ_BASIC_PHONE_STATE` / vendor permissions (Amazon, Huawei, Samsung) injected by adapters →
  disclose what the SDKs collect, using each network's own data-safety declaration.
- Special access (`PACKAGE_USAGE_STATS`, `WRITE_SETTINGS`, `SYSTEM_ALERT_WINDOW`) → each needs an
  in-app rationale screen before the system settings deep-link.
- `FOREGROUND_SERVICE_SPECIAL_USE` → the `<property>` subtype string is what review reads; make it
  describe the actual behaviour.
