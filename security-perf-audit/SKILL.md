---
name: security-perf-audit
description: Use this skill when the user asks for a security and/or performance audit of an Android app — e.g. "audit security + performance của app này", "check xem app có leak không", "app khởi động chậm, đo giúp tôi", "chuẩn bị submit Play, check xem có gì bị reject không", "kiểm tra baseline profile / macrobenchmark", "quét CVE của dependencies", or "app này backup những gì". Investigates and reports; proposes fixes but does not apply them without being asked. Built for vulcanlabs-style apps (co.vulcanlabs.library BaseApplication + OptimizedAdsManagerV2 + AdMob mediation), where the highest-value findings are per-app overrides that fail silently — an empty getPublicKeyOfGoogle() disabling purchase verification, a placeholder AppsFlyer token in the production flavor, ad-SDK backup rules the app never chose. The manifest, dependency, R8 and Baseline Profile parts apply to any Android repo.
version: 0.1.0
---

# Security & performance audit of an Android app

## What this is

A **read-mostly investigation** producing a findings report. Fixes are proposed, not applied — most
are app-specific judgement calls (whether `QUERY_ALL_PACKAGES` can go depends on how *that* app
lists packages), and the user decides which to take.

Two things make this skill worth invoking over just reading the code:

1. **The vulcanlabs checks** in `references/vulcan-baselib.md`. These are per-app overrides that
   fail silently and that no generic Android audit looks at. They repeat across the app portfolio.
2. **The traps** in `references/runtime-and-device.md`. Emulator and UI-driving failures that cost
   hours and whose error messages name the wrong cause.

## Ground rules

- **Verify every finding in the code before reporting it.** A grep hit is a lead. Read the call
  site, and where a library's behaviour is the claim, read its bytecode (`javap -c -p`). Report what
  you confirmed, and say plainly when something is unverified.
- **A CVE is not a finding until it ships.** R8 strips most transitive code. Check
  `apkanalyzer dex packages --defined-only` on the release APK before writing it up.
- **Ask before changing anything.** Report first. If the user says fix, then fix — and re-verify.
- **Verification means build + lint + tests**, all three: `assembleDevDebug`, `lintDevDebug`,
  `testDevDebugUnitTest`. Lint catches things the compiler and the tests both pass over. Note any
  pre-existing failure as pre-existing rather than fixing it silently.
- Emulator timings are for before/after comparison, never as absolute numbers.

## Pass order

Work in this order — each pass makes the next cheaper. Report at the end of each; do not wait until
everything is done.

### 1. Static, no device needed

```
python3 <skill>/scripts/osv_scan.py deps.txt result.json     # after :app:dependencies
python3 <skill>/scripts/manifest_audit.py <merged manifest> <merger report>
```

- Run the vulcanlabs checks — `references/vulcan-baselib.md`, all seven. Fastest findings here.
- Manifest, backup, package visibility, exported components, release flags —
  `references/android-hardening.md`.
- Flavor source sets against `productFlavors`: a mis-named directory (`stagging/` for a `staging`
  flavor) is a startup crash only that flavor shows.
- Committed credentials in `fastlane/`, CI config, `local.properties` handling in the build file.
- Anything the build produces that should not be tracked — a signed AAB sitting in `app/<flavor>/`.

### 2. Runtime instrumentation

`references/runtime-and-device.md`. LeakCanary, StrictMode, a main-thread watchdog. If the repo has
none of it, that is the finding — report the gap and offer to add it rather than installing it
mid-audit.

### 3. Performance

Also `references/runtime-and-device.md`. Startup timing, Baseline Profile coverage, Compose
stability metrics, resource size. Judge a Baseline Profile by which packages it covers, not by its
line count.

### 4. Play readiness

The Data safety inputs and policy declarations at the end of `references/android-hardening.md`.
Collect these from the *merged* permission list, not the app's own manifest.

## Reporting

Each finding needs four things, in this shape:

> **What is wrong**, in one line, from the user's side.
> **The evidence** — the file and line, the bytecode, the logcat line, the device output.
> **What it costs** — concretely. "Two installs share one Firebase installation id and attribution
> breaks", not "may cause issues".
> **Status** — fixed / open / accepted / rejected, with the reason when accepted or rejected.

"Accepted" and "rejected" are real outcomes and belong in the report. `isShrinkResources` measured
at 26 KB against a real risk is a rejection worth recording, so the next person does not re-litigate
it.

For a substantial audit, offer the report as an HTML artifact — it is usually shared with a team,
and the ledger-of-findings shape reads badly in terminal scrollback. Save a copy into the repo's
`docs/` if the user wants it versioned.

## What not to do

- Do not run all four passes silently and report once at the end. Findings are actionable the moment
  they are confirmed.
- Do not treat a lint warning count as a score. Read the ids; most are `GradleDependency` noise.
- Do not "fix" a failing test to make the suite green. Report which side is wrong and ask.
- Do not report a permission an SDK injected as if the app asked for it — `manifest_audit.py`
  attributes each one for exactly this reason.
- Do not recommend removing an ad SDK, changing the DI graph, or restructuring modules as part of an
  audit. Note it and stop.

## Files

```
references/vulcan-baselib.md      the co.vulcanlabs.library checks — run these first
references/android-hardening.md   manifest, backup, visibility, release, Play policy
references/runtime-and-device.md  LeakCanary/StrictMode, benchmarks, emulator + UI traps
scripts/osv_scan.py               Gradle tree -> OSV.dev advisories
scripts/manifest_audit.py         merged manifest -> permissions with blame, exported, backup
```
