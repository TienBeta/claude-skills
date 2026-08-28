# False-positive patterns

Why credible testers file bugs that are not bugs. Work down this list **before** concluding the
code is wrong — each pattern is cheap to check and expensive to miss, and each entry says how to
prove or disprove it rather than merely suspecting it.

None of these mean the tester was careless. Most are the product of a build, an environment or a
document that changed without them; several are genuine bugs *in the wrong place*.

---

### 1. Stale build

The tester ran an older build than the one that has the fix, or an install silently did not replace
what was there.

**Prove it:** get the version name/number and build time from the running build and compare with the
commit that changed the behaviour. If the version predates the change, the report is answered — ask
for a re-test rather than analysing further.

### 2. Wrong variant or environment

Debug vs release, staging vs production, sandbox vs live. Variants differ deliberately: different
endpoints, different keys, different feature flags, different names, different optimisation.

**Prove it:** identify which variant the tester ran, then diff what that variant configures against
the one they expected. If the reported behaviour is the configured behaviour of the variant they
ran, it is not a bug — say which variant would have shown what they expected.

### 3. Debug-only behaviour reported as a product bug

Development builds carry things that never ship: inspector and validator overlays that intercept
input, test placements, verbose logging, strict-mode dialogs, leak notifications, disabled
optimisation, feature flags left on.

**Prove it:** list what the debug build enables, then re-test with it off, or test a release build.
This is the single most common cause of "the button does nothing" and "there is a weird box on the
screen".

### 4. Optimised-build-only behaviour, reported as "works on debug"

The mirror image, and a real bug more often than not: code stripping, minification, obfuscation and
resource shrinking break reflection, serialisation and dynamic lookups only in the optimised build.

**Prove it:** if it reproduces in release and not in debug, look at the keep/exclusion rules and at
anything resolved by name at runtime. Do not dismiss it because the debug build is clean — that
asymmetry is the evidence.

### 5. Leftover state from a previous version

Upgrade installs carry stored preferences, caches, databases and session tokens. A migration that
was never written, or was written for a different old shape, only shows on upgrade — never on the
clean installs developers use.

**Prove it:** compare a clean install with an upgrade from the version the tester had. If only the
upgrade path breaks, the bug is real and it is the migration — a different fix from what the ticket
asks for.

### 6. Permission or entitlement state the tester never granted

The feature is gated on something granted outside the app: a system permission, a subscription, a
role, an account flag, an OS-level setting. Denied-permanently in particular looks identical to
"broken" from the outside.

**Prove it:** read the gate, then check the tester's actual state. If the gate is correct but the
app gives no feedback when it fails, that is still a finding — a silent gate is a UX bug, filed as
"the feature does nothing".

### 7. Platform-version behaviour change

The platform tightened a rule at a version boundary — background work, notifications, storage,
package visibility, alarms, autoplay, cookies, clipboard. The app is complying; the tester's device
crossed the boundary.

**Prove it:** identify the version where the rule changed and link the platform documentation. The
verdict is "not a bug, platform restriction" *only* if the app degrades gracefully; if it fails
silently on the newer version, that is a real bug about the fallback, not about the feature.

### 8. Vendor-modified OS or hardened environment

Some device vendors and some managed/enterprise environments add restrictions no documentation
covers: killing background processes, blocking autostart, limiting notifications, restricting
network. Browser equivalents: extensions, blockers, private mode, locked-down profiles.

**Prove it:** run the same build in a stock environment. Same build, different result → environment.
The honest verdict names the restriction and, where possible, what the app can do about it.

### 9. Locale, script direction, and text expansion

Reproduces only in one locale: a translation two or three times longer than the original, a
right-to-left script mirroring a layout, locale-specific number, date or currency formatting, a
missing plural form.

**Prove it:** switch to the reported locale and re-render. Then check the same screen in the longest
locale the project ships — if the report is real, its siblings usually are too, and that is the
spread check.

### 10. Timing — screenshot of a transient state

The evidence captures a moment: a skeleton or placeholder mid-load, a mid-animation frame, an empty
list before the first emission, a value before its update lands.

**Prove it:** reproduce and watch it settle. If it settles correctly, the finding is either nothing,
or a genuine one about how long it takes or how the loading state looks — say which.

### 11. Something drawn over the app

A banner, an interstitial, a promo, a system dialog, a keyboard, a tooltip or an OS overlay covers
the control. Reported as "the button does nothing" or "the layout is broken".

**Prove it:** look at the full screenshot rather than the region the tester circled, and check what
the app can show at that moment. If an overlay can cover an interactive control, that *is* the bug —
in the overlay's placement, not in the control.

### 12. Emulator or simulator artefacts

Fake hardware reports fake numbers and renders differently: memory and storage figures, sensors,
cameras, biometrics, notches and insets, fonts, no installed third-party apps, no real accounts.

**Prove it:** reproduce on real hardware before reporting anything about measurements, hardware
capability or system-bar rendering.

### 13. Expectation drift — the spec moved

The tester is testing against an older design, an older ticket, or the previous release's
behaviour. The change was deliberate and is documented, but the document did not reach them.

**Prove it:** find the document or commit that changed it, and quote it with its date. This is the
cleanest "not a bug" verdict there is, and it is worth phrasing so it can be pasted straight back
into the ticket.

### 14. Undocumented behaviour — neither side is wrong

No spec, no test, no comment covers it. The tester expected one thing, the code does another, and
nothing ever said which is correct.

**Do not** resolve this as "not a bug" — that decides a product question by default. State that it
is unspecified, give both readings, and hand the decision back with a recommendation. Whatever is
decided, the fix includes writing it down.

### 15. The report is right, the diagnosis is wrong

The symptom is real; the ticket's title names the wrong component, so the fix goes to the wrong
place and the bug survives it.

**Prove it:** verify the symptom independently of the ticket's explanation. When they diverge, lead
the report with the real location — the title will otherwise drive everyone who reads it.

---

## Using this list honestly

The failure mode of a list like this is reaching for it to make a difficult bug go away. Two
guards:

- An environmental verdict must name the **specific** cause and how the tester can confirm it
  themselves. "Probably a device thing" is not a verdict.
- If a pattern here explains the symptom **but the app fails badly when it happens** — silently,
  confusingly, or destructively — there is still a real finding. Report both: why it happened, and
  what the app should have done instead.
