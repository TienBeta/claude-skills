# Verification routes

One recipe per issue type. Each says what counts as proof, how to get it, and — the part that
matters — **when that route cannot settle the question** and you must escalate rather than conclude.

Nothing here assumes a stack. The recipes name what to look for, not where it lives — detect the
project's own resource formats, commands and runners only where you do not already know them
(SKILL.md §1 gates that read).

**Any step below that runs the app, boots an emulator or device, or triggers a full build or a
benchmark goes through the ask gate in SKILL.md Ground rules first.** These recipes describe *how*
to get the proof, not permission to go get it.

---

## Text, typo, translation, missing or wrong string

**Proof:** the resource files themselves. No runtime needed, and running it proves less than
reading it — one screen shows one locale.

1. Take the exact string from the report or the screenshot. From the repo root,
   `~/.claude/skills/bug-audit/scripts/find_ui_string.sh "<text>"` maps it to a key, every locale
   defining that key, and every code site that uses it, across common i18n formats. It matches the
   **value** side of an entry, so a key named after the text is not mistaken for a definition of it,
   and it ranks an exact value match first. Output is capped; widen with `CAP=n` / `KEY_CAP=n`.
2. Check **every** locale file, not just the default. The usual finding is not a typo in one
   language but a key missing in some locales, or present but never translated.
3. If the string is not in any resource file, it is hard-coded in source — which is often the real
   finding, since it can never be translated.
4. Check where the key is *used*, not only defined. The same key rendered in two places may be
   correct in one and wrong in the other; the wrong string may be a wrong key rather than wrong text.
5. Placeholders and plurals: count and order the format arguments in every locale. A locale with a
   different argument count is a crash waiting for that locale, not a typo.

**Escalate when** the string is assembled at runtime from parts, or chosen by logic. Then it is a
logic issue — write the test.

---

## Layout, spacing, colour, truncation, overflow, dark mode

**Proof:** the rendered result, in the reported conditions. Reading layout code and imagining the
output is not proof; the whole class of bug lives in what the code does *not* say.

1. Reproduce the reported conditions exactly, all of them: locale, theme, font scale / zoom,
   screen size or window size, and the data that fills the view. Most reported truncation reproduces
   only with the tester's data — long names, long translations, empty lists.
2. Capture the actual state — a screenshot, a rendered snapshot, a DOM/view-hierarchy dump.
   **Ask before this step**: it needs a running app.
3. Compare against the design source the project actually uses. If none exists, say so: the verdict
   becomes "undocumented, needs a decision", not "not a bug".
4. Before blaming the layout, check what is drawn **over** it. Overlays, banners, promos,
   debug-only inspectors and dialogs are all reported as "the layout is broken" and as "the button
   does nothing".

**Traps that waste hours here** — check these before concluding a UI does not respond:

- **Debug-only overlays and validators intercept input.** Many ad, analytics and inspection SDKs
  ship a debug mode that draws over the app and swallows touches or clicks. If the build shows one,
  turn it off through the project's own build flag and re-test before reporting anything about
  taps.
- **Animations and skeleton states.** A screenshot taken mid-transition shows a state that never
  settles that way. Re-capture after the UI is idle.
- **Emulator/simulator rendering differs** from devices for fonts, insets, cutouts and system bars.
  A cut-off status bar on an emulator is usually the emulator.

**Escalate when** the layout depends on state that is hard to reach. Drive it from a test or a debug
entry point rather than clicking toward it repeatedly.

---

## Logic, state, calculation, wrong data

**Proof:** a **failing test**. Write it before you finish diagnosing. It converts an argument into a
fact, it survives the review, and it becomes the regression test the fix ships with.

1. Find the smallest unit that owns the behaviour — the function, the reducer, the view-model,
   the service method.
2. Write a test that feeds it the reported input and asserts the **expected** output. Run it —
   **ask first**, running the suite is a build.
   - **It fails** → the bug is real and located. The failure message *is* the evidence for the report.
   - **It passes** → the unit is fine. The bug is in what feeds it, in what renders it, or the
     report's premise is wrong. Move up one layer and repeat; do not conclude yet.
3. Follow the project's existing test conventions — file placement, naming, fixture and mock style.
   A test that looks foreign to the suite will not be kept.
4. Watch for the bug being in the **test's** assumptions: if an existing test already asserts the
   behaviour QC calls wrong, that is a spec conflict, not a code bug. Escalate it as a decision.

**Escalate when** the wrong value comes from I/O, a cache, or a migration — then it is a data issue,
and the proof is the stored state, dumped and shown.

---

## Crash, exception, ANR, freeze

**Proof:** the stacktrace, mapped to the exact version that produced it.

1. Get the trace. A report without one is an intake gap — ask for it before analysing, since
   everything else is guessing.
2. **Deobfuscate/symbolicate against the build the tester ran.** Line numbers from a different
   build point at the wrong code and send the whole triage sideways.
3. Read from the topmost frame **inside the project's own code**, not the framework frames above it.
   Framework frames say what broke; project frames say who broke it.
4. Read the exception type literally: a null/undefined access, an index out of range, an illegal
   state and a timeout are four different bugs with four different fixes.
5. For a freeze/ANR, the trace of the **blocked main/UI thread** is the evidence — what it was
   waiting on. A frozen UI is almost always I/O, a lock, or a synchronous call that should not be.
6. Check the crash-reporting dashboard if the project has one: how many users, since which version,
   on which OS versions and devices. That decides priority, and the "since version" answers the
   regression check for free.

**Escalate when** the trace bottoms out entirely in framework or third-party code. Then the question
is which project call put it in that state — find the call site.

---

## Navigation, lifecycle, back behaviour, state restoration

**Proof:** the code path, plus a run when timing or process death is involved.

1. Trace the route: what triggers the transition, what state is passed, what is saved and restored.
2. Reproduce the tester's *exact* path. These bugs are path-dependent — reaching the same screen a
   different way often works fine, which is why they come back as "cannot reproduce".
3. Test the hostile cases explicitly, because testers hit them by accident: backgrounding and
   returning, rotation or resize, process death and restore, deep link or direct URL entry into the
   middle of a flow, double-tap on the trigger, back pressed during a transition.
4. Duplicate-navigation bugs are usually a missing guard on a rapid second event, not a routing bug.

---

## Permission, OS/platform-version, device-specific behaviour

**Proof:** the version branches in the code, read against the reported version — and an explicit
statement of which versions are affected.

1. Find every version check around the behaviour. Reports of the form "works on my phone, not on
   the tester's" are version branches until proven otherwise.
2. Build the small matrix that matters: reported version, project minimum, current target. A verdict
   here must name the affected range, not one device.
3. For permissions, separate the three states — never asked, denied once, denied permanently — plus
   revocation while the app is backgrounded. They look identical to a tester and behave differently.
4. Check whether the platform *changed the rules* at the reported version. Background execution,
   notifications, storage, package visibility and exact alarms all tightened at specific versions;
   "the OS now forbids this" is a legitimate verdict with a link to the platform documentation.
5. Vendor-modified OS builds add restrictions the platform does not document — aggressive process
   killing, autostart, notification limits. When the report is device-specific and the code has no
   matching branch, this is the likely cause. Prove it by testing the same build on a stock device.

---

## Performance, battery, memory

**Proof:** a measurement, before and after. Never an impression.

This is the most expensive route in the file — release builds, repeated runs, a device. **Ask before
starting it**, and say what the verdict looks like if the user would rather not spend it.

1. Measure with the project's own tooling if it has any; that is what its numbers are comparable to.
2. Always **release-mode or the closest available**. Debug builds carry instrumentation, disabled
   optimisation and extra logging; their numbers are meaningless as absolutes.
3. Repeat runs and report the spread. One run is noise.
4. Emulator and simulator timings are for **relative** before/after comparison only, never as
   absolute numbers to quote in a ticket.
5. Separate the question: is it slower than before (a regression — bisect it), or slower than
   expected (a target — say whose target and where it is written)?

---

## Payments, entitlements, ads, analytics — the money paths

**Proof:** the gating code plus the environment configuration. Behaviour here differs between
environments **by design**, so a runtime observation without its environment is not evidence.

1. Establish which environment the tester ran: sandbox vs production keys, test vs live accounts,
   test ad units vs live ones, debug analytics vs production streams.
2. Read the gate before the feature. "The paid feature is locked for a paying tester" is usually
   entitlement state or a caching layer, not the feature.
3. Never conclude an ad, purchase or event bug from a debug build alone. Test placements behave
   differently, events are frequently routed elsewhere or dropped, and inspector overlays interfere.
4. Verify analytics claims at the sink — the dashboard or a network log — not at the call site. The
   call being present proves nothing about delivery.
5. Any fix here gets the blast-radius flag in the report.

---

## Intermittent — "sometimes", "randomly", "happens once a day"

**Proof:** the race or the state dependency, found in code. Not repetition.

1. **"Could not reproduce in N tries" is not evidence.** Never let it become a verdict on its own.
2. Look for the usual sources: concurrent writes to shared state, a callback ordering assumption,
   a request that can return after its screen is gone, a cache that is sometimes warm, time or
   timezone boundaries, a first-run path that only a fresh install takes.
3. Look for what differs between the runs where it happens: fresh install, slow network, cold
   start, a specific account, a background return.
4. If the code shows a plausible race, the verdict is "real bug" with the race named — a rare
   symptom does not lower the confidence once the mechanism is on the page.
5. If nothing is found, say inconclusive and name what would settle it: a log line at the suspect
   point, a stress test, or the tester's session recording.

---

## Cross-cutting: running the thing

Whatever the route, before running anything:

- Build and install the **variant the report names**. Testing a different variant answers a
  different question, and this is the single most common source of false verdicts.
- Confirm the running build's version matches the one under test — print it, do not assume the
  install succeeded or replaced what was there.
- Start from clean state when the report involves first run, onboarding, migration or entitlements.
  Leftover state from a previous version is its own class of false positive.
- If the environment cannot run the build at all (no device, no credentials, no access), say so in
  the report and route to static evidence. An honest "verified by code reading only" is fine; a
  runtime claim you did not run is not.
