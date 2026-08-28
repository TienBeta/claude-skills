# Runtime instrumentation, benchmarks, and the device traps

## LeakCanary + StrictMode

If the repo has neither, that is a gap to report, not something to install mid-audit — say so and
offer. When present:

- LeakCanary must be `debugImplementation` only. Leaks in the ad SDKs are common and not
  actionable; only app-code leaks are findings.
- StrictMode with `penaltyLog`, not `penaltyDeath` — the base lib, Firebase and AdMob all touch
  disk on the main thread during their own startup, so dying on someone else's violation makes the
  debug build unusable without telling you anything.
- Leave `detectUntaggedSockets` and `detectNonSdkApiUsage` out. They fire constantly from
  dependencies and bury real violations.
- **Add a main-thread watchdog too.** StrictMode cannot see a binder call — it detects disk,
  network, unbuffered IO and explicit `noteSlowCall`. A `queryAndAggregateUsageStats` blocking the
  main thread for hundreds of milliseconds is invisible to it. A watchdog that just measures
  elapsed time cannot be blind that way.

```
adb logcat | grep -E "StrictMode|LeakCanary|<watchdog tag>"
```

## Baseline Profile and macrobenchmark

```
GEN=<pkg>.benchmark.BaselineProfileGenerator
adb uninstall <pkg>          # or the onboarding journey starts already onboarded
adb root
./gradlew :app:generateBaselineProfile \
  -Pandroid.testInstrumentationRunnerArguments.class=$GEN
```

Then judge the result by coverage, not by line count:

```
grep -oE 'L<pkg path>/ui/[a-z]+/' baseline-prof.txt | sort | uniq -c | sort -rn
```

A package with **1 entry and no method bodies** means the journey never reached that screen. A
profile can grow by thousands of lines while covering less of the app.

### Environment requirements, each of which fails obscurely

| requirement | symptom when wrong |
|---|---|
| `google_apis` system image (not Play Store) | `adb root` refused; profile unreadable from `/data/misc/profiles` |
| API 35, not 36 | `Unable to confirm activity launch completion []` |
| AVD ≥ 3 GB RAM | `Can't find service: package`, `ShellCommandUnresponsiveException`, `Test run failed to complete. Expected N tests, received 0` |
| class filter | without it the task also runs every `StartupBenchmark` case, doubling the run |

The RAM one is worth its own note: check `hw.ramSize` in `~/.android/avd/<name>.avd/config.ini` for
a **malformed value**. `hw.ramSize=3072G` is silently replaced with 2048 MB, the guest sits near its
ceiling, and lowmemorykiller takes `adbd` mid-run. The emulator log says
`INFO | Increasing RAM size to 2048MB` and nothing else does.

Expect `Unstable profiles during iteration N` on every iteration of an ads-heavy app — each pass
fills a different ad, so the recorded set never settles and the rule emits the union. It is a
warning, not a failure.

## Driving the UI from a benchmark or a script

These rules cost hours to learn:

- **Never press back as a fallback.** The first step of a journey runs ~600 ms after launch, while
  the splash is still up, so nothing matches. A "nothing matched → `pressBack()`" fallback walks out
  of the app; every later step then runs against the launcher and the run records nothing while
  appearing to work. When nothing matches, **wait**.
- **Read logcat before theorising.** `adb logcat -v time -s UiDevice:D Benchmark:D TestRunner:I`
  prints every selector the journey searched and every tap. One read of that log names the problem;
  guessing at selectors does not.
- **The AdMob native ad validator overlays the UI on any emulator** (always a test device). Its card
  sits over the Continue button and its "See issues" swallows the tap. Aim near the button's right
  edge to clear it. `NATIVE_AD_DEBUGGER_ENABLED=false` in the manifest reaches the merged manifest
  and does **not** suppress it on GMA next-gen 1.0.1.
- An App Open Ad, a notification prompt and the Ad Inspector can all appear between launch and
  Home. Handle each by name, in a loop, with a step budget.

## Measuring what a change was worth

Emulator numbers are for before/after only, never as absolutes. Report median and min:

```
python3 - <<'PY'
import json
d = json.load(open("<...>-benchmarkData.json"))
for b in d["benchmarks"]:
    m = b["metrics"]["timeToInitialDisplayMs"]
    print(f'{b["name"]:32s} min {m["minimum"]:7.1f}  median {m["median"]:7.1f}')
PY
```

For APK size, measure the source rather than the APK — a lossless-encoded `res/` is the usual
finding, and `git ls-tree -r -l` before/after gives an honest number.

```
find app/src/main/res -name '*.webp' -o -name '*.png' | xargs ls -S | head -20
```

Anything over ~1 MB is worth re-encoding at q90; a 4 MB splash is almost always lossless webp.
