---
name: bug-audit
description: Verify a QC / tester bug report against the code before anyone fixes it — "QC báo lỗi này, check xem có phải bug thật không", "issue BT-1234, double check code giúp tôi", "check this before I fix it", "is this a real bug or did QC misread the spec?". Proves or disproves the report, naming the mechanism with file:line or saying plainly that it could not; for a confirmed bug only, lays out the fix options that genuinely exist with their risk, blast radius and effort for the user to choose from, then implements the chosen one and verifies it. Repo-agnostic. Does not commit unless asked.
version: 0.8.0
---

# Triage a QC issue: prove it, or disprove it

## What this is

One QC issue in, one **verdict** out — backed by evidence a sceptic would accept. If the bug is
real, the verdict is followed by the fix options that genuinely exist, and the user picks one before
any code is written.

The value is not in fixing faster. It is in **not fixing the wrong thing**: a large share of QC
reports are environment, stale builds, or an expectation the spec never promised, and each one of
those "fixed" costs a real change to working code.

Two failure modes this skill exists to prevent:

1. **Rubber-stamping.** Reading the report, finding code that plausibly does that, and writing
   "confirmed". A plausible story is not a mechanism.
2. **Dismissing.** Failing to reproduce and calling it QC's fault. "Not reproducible" is a
   statement about what you tried, and it must say what would settle it.

## Ground rules

- **"Confirmed" needs a mechanism.** Name the path: the entry point, the state that makes it go
  wrong, the line that produces the wrong output — with `file:line`. If you cannot draw that line
  end to end, the verdict is *inconclusive*, not *confirmed*.
- **"Not a bug" needs a source of truth**, never an opinion. A design document, a spec, a comment
  stating the intent, or an existing test asserting exactly this behaviour. Quote it. Without one,
  you have *undocumented behaviour*, which is a discussion, not a dismissal.
- **A negative result is only as good as the command that produced it.** Before any claim of the
  form "the code never does X" — the §3 regression and spread checks included — re-read the command
  that found nothing and confirm it looked where X would live. A `--include=*.kt` that silently
  drops the manifest and the build files, a path argument that misses the module, a case-sensitive
  pattern against a mixed-case symbol, a grep for the current name when the tester ran the old one:
  each manufactures the absence it reports. Absence needs the same receipt as a presence — name what
  the search covered.
- **Suspect the report before the code, and the environment before the logic.** Most false
  positives are environmental — `references/false-positive-patterns.md` catalogues them and how to
  prove each.
- **Use the cheapest evidence that actually settles it**, and escalate only when it does not.
  `references/verification-routes.md` maps issue type → the proof that is sufficient for it.
- **Stop when the route's proof is in hand.** §2 names the sufficient evidence for each issue
  type. Once you hold it, gathering is over — more greps are not extra rigour, they are cost. The
  only sanctioned addition is the §3 context block (regression / spread / test gap), which is
  bounded and fixed, not open-ended searching.
- **Ask before spending on an expensive tool.** External services (Figma, Jira, Notion, Drive, a
  dashboard), a web fetch or search, spawning a subagent, a full build, an emulator or device run —
  **never start one on your own initiative mid-triage.** Ask first, in one short message naming
  **which sub-question needs it**, **what it costs**, and **what the verdict looks like without it**
  (which claims stay proven, which drop to *inconclusive*). Do not call the tool while waiting.
  **Skipping is a normal answer, not a failure**: "claim A proven; claim B needs the design and you
  chose to skip it" is a complete deliverable — report it as one, not as a hole. Never call such a
  tool merely to test whether you have access; a permission error costs the same as a successful
  call, and **a URL in a repo doc is not evidence of access**. Once approved, fetch the one cheapest
  schema that answers it — never a bundle — and try once.
  Exceptions, no others: **the user named that source themselves** (handing you a ticket link *is*
  naming it), or a call to that same service already succeeded in this conversation.
- **One command, one purpose.** Batch *independent* commands into a single turn — that is what
  keeps round-trips down. But never widen a command's output while you are there: no `head -60` of a
  file the verdict does not turn on, no dumping fifty lines to read five. Every extra tool call
  re-reads the whole conversation, so a "while I'm at it" read is never free.
- **Do not fix while triaging.** Verdict first, options second, user chooses, then code. Resist
  "while I'm in here" — an unrelated cleanup inside a bug fix hides the fix from review.
- **One issue, one verdict.** If the ticket bundles several symptoms, split it and give each its
  own verdict; they routinely have different causes and different answers.
- **Report the environment you assumed.** Every verdict is conditional on a build, a version and a
  device/browser. State them, even when guessed.
- Write the report in the language the issue and the user are written in. Identifiers, paths, log
  lines and commands stay verbatim.

## 0. Intake — normalise the report before touching code

Whatever form it arrives in, restate it in this frame first. Doing this in writing catches
underspecified reports early, before hours go into them.

| Field | Notes |
|---|---|
| Symptom | What the tester saw, in their words |
| Steps | The exact sequence; note where the report stops being specific |
| Expected | And **where the expectation comes from** — spec, prior build, or assumption |
| Actual | Observed result |
| Environment | Device/browser, OS version, build variant (debug/release, which flavour/env), app version, locale, account state |
| Attachments | Stacktrace, screenshot, video, log |

By source:

- **Pasted text** — usually the least complete. Fill the frame, mark unknown fields as unknown.
- **Ticket link (Jira / Notion / GitHub)** — a link the user hands you is them naming that source,
  so fetch it without asking, and **read the comments**; the real repro, the "still happens on build
  N", and the previous dev's findings live there, not in the description. A link you found yourself
  — in a doc, a plan, a code comment — is *not* the same thing: that one goes through the ask gate.
- **Screenshot / video** — read the exact on-screen strings and UI state out of the image. A visible
  string is the fastest entry point into the code — run, from the repo root:
  `~/.claude/skills/bug-audit/scripts/find_ui_string.sh "<text>"` (the path is the skill's own, not
  the project's). Note the locale, the theme, and anything overlaying the screen.
- **Log / stacktrace** — start from the topmost frame inside the project's own package, not from the
  framework frames above it. Match the line numbers to the version the tester ran, not to `HEAD`.

**Missing fields.** Two rules, no third option:

- If the missing field **decides the verdict** — build variant for anything gated by environment,
  OS version for anything version-branched, locale for text and layout, account/entitlement state
  for anything paid — ask one question naming the field and why it matters, and wait.
- Otherwise **state the assumption** in the report and continue.

Then classify the issue into a route (§2) and go.

## 1. Recon — only what you do not already know

Recon is **gated, not routine**. Context already in front of you is free; context you go and fetch
costs a round-trip, and at working size every tool call re-reads everything before it.

**First, take stock of what you already have.** A loaded `CLAUDE.md` / `AGENTS.md`, memory files,
findings from earlier in this conversation, an index of the project you have already built. If that
already gives you the stack, the layout and where the issue's area lives, **recon is done** — say so
in one line and go to §2. Do not re-open `README`, `docs/`, plans or briefs to confirm what you
already know.

With no such context, read only to close a gap the verdict actually depends on:

| Read | Only when |
|---|---|
| The one doc covering the area the issue touches | The verdict could be "not a bug — works as specified" and you need a source of truth to quote. One doc, not the doc set. |
| A brief / plan / ADR / changelog | No technical doc covers it and you must answer "was this behaviour ever promised?" |
| The module layout | Grepping the symptom did not find the code. |
| Build / lint / test commands | You have reached §5 and are about to run them. **Not before** — a triage that ends in "not a bug" never needs them. The CI config is the most reliable source; note the variant/environment names while you are there. |
| Two or three neighbouring files + the nearest tests | You have reached §5 and are about to write code, so the fix matches the house style. |

Never assume the stack, the layout or the commands — but *already known* is not *assumed*. The rule
bans guessing, not remembering.

## 2. Verification routes — branch on the issue type

Each row is the **cheapest proof that can settle that kind of issue**. Full recipes, and when a row
is not enough, in `references/verification-routes.md`.

| Issue type | Sufficient proof |
|---|---|
| Text, typo, translation, missing string | Read the resource files and every locale. No runtime needed. |
| Layout, spacing, colour, truncation, dark mode | **[ask]** Run it and look — a screenshot of the actual state, at the reported locale/theme/size. |
| Logic, state, calculation, data | **[ask]** A **failing test** that reproduces it. Write it before diagnosing further; it is the proof and it becomes the regression test. |
| Crash, exception, ANR/freeze | The stacktrace, mapped to the version the tester ran. |
| Navigation, lifecycle, back/restore behaviour | Trace the code path — free; **[ask]** only if state or timing forces you to run it. |
| Permission, OS/platform-version behaviour | Read the version branches, then check against the reported version. Version matrix, not one device. |
| Performance, battery, memory | **[ask]** Measure before and after. Never eyeball, never trust a debug build's numbers. |
| Money paths — payments, ads, entitlements, analytics | Read the gates **and** the environment config — free. **[ask]** before any release-build check; never judge from a debug/sandbox build, the behaviour differs by design. |
| Intermittent / "sometimes" | Find the race or the state dependency in code. Treat "could not reproduce in 5 tries" as no evidence at all. |

**[ask]** marks a route that cannot be walked without an expensive run — an emulator, a device, a
full build, a benchmark. Take those through the ask gate in Ground rules **before** starting, not
after: name the claim that needs the run, what it costs, and what the verdict looks like without it.
Unmarked routes are all reading and need no permission.

If an issue spans two rows, run both.

**Escalation is bounded.** A clean cheap route is not proof of absence — but escalating means moving
to the **next route in the table, once, with a stated reason**. It does not mean widening the route
you are already on: more greps, more history, more neighbouring files. If you cannot say in one
sentence *which* new route you are running and *what result would change the verdict*, you are not
escalating, you are browsing — write the verdict you already have.

So: **stop** applies once you hold the route's proof. **Escalate** applies when a route ran,
produced nothing, and the report is still specific enough to name a *different* route. Neither one
licenses open-ended searching.

## 3. Verdict — one of six, stated first, before the reasoning

- **Real bug.** Mechanism named, evidence attached.
- **Real bug, different cause than reported.** The symptom is genuine, the diagnosis in the ticket
  is not — say where it actually lives, since the ticket's title will otherwise drive the fix.
- **Not a bug — works as specified.** Quote the spec, doc or test. Link it.
- **Not a bug — environment or build.** Name the environmental cause specifically
  (`references/false-positive-patterns.md`), and say how the tester can confirm it themselves.
- **Not reproducible.** List what you tried, in what environment, and exactly what information or
  access would settle it.
- **Inconclusive.** What is blocking, and what would unblock it. An honest inconclusive beats a
  confident guess.

Then, for every verdict except the environmental ones, add these four — they change the priority
and sometimes the fix:

- **Regression check.** Did a recent change introduce this? `git log -S'<symbol>'`,
  `git log -L`, or `git blame` on the responsible lines. A regression from last week is a different
  decision from a bug that has always shipped.
  **Search on what the tester reported, not only on what the code says now.** Run `git log -S` over
  the exact string, label or symbol *from the report* — the wrong one. If the code has never
  contained it, that search is what finds the screen, string or flag that was renamed or deleted out
  from under the tester, and *that* is the answer to "not reproducible": not "you are wrong" but
  "here is the build you were on and here is the commit that removed it." Skipping this turns a
  useful verdict into a dead end.
- **Spread check.** The same mistake usually repeats. Search for the pattern elsewhere and list the
  other sites — QC found one, you report all of them.
- **Test-gap check.** If the area has tests and they pass, say why they missed it — wrong
  assumption, missing case, mocked past the bug. That gap is part of the finding.
- **Blast-radius flag.** Warn explicitly when the fix site sits on a money or trust path —
  payments, entitlements, ads, authentication, analytics, data deletion. Breaking those costs more
  than the original bug.

## 4. Fix options — only after a confirmed bug

**No options unless the verdict is a confirmed bug.** *Not reproducible*, *not a bug* and
*inconclusive* end at the verdict and its context block — never append an A/B/C menu for a fix
nobody has agreed is needed. If the spread check turned up something genuinely worth cleaning, it
gets **one sentence in the Context block** ("spread: X and Y disagree — worth its own ticket"), not
an options menu. Offering fixes for an unconfirmed bug is exactly how a triage turns back into the
thing this skill exists to prevent.

Propose the options that **honestly exist**. If there is one sane fix, present one and say so;
manufacturing three to look thorough wastes the user's decision. If a real trade-off exists —
narrow patch vs. correct redesign, fix at the call site vs. at the source — present both.

Each option carries:

- **What it does**, in one line.
- **Where** — `file:line`, plus a short patch preview of the changed lines. Not prose about the
  change: the change.
- **Risk and blast radius** — who else calls this, what else reads this state, what could break.
  Rate it: *contained* / *needs retest of X* / *touches shared core*.
- **Effort** — number of files and rough size, so a pre-release quick fix can be told apart from
  doing it properly.
- **The test that proves it** — which test, at which level.

Include **"do not fix"** as a peer option whenever it is defensible — cosmetic, unreachable in
production, or a workaround that costs more than the symptom. Give the reason; that is a
legitimate engineering answer, not laziness.

Close with a one-sentence recommendation and why. **Then stop and wait for the choice.**

## 5. Implement the chosen option

- **Read the conventions now** — two or three files next to the one you will touch, plus the
  nearest tests. §1 defers that read to here, so it has not happened yet. The fix should look like
  the code around it.
- Add the regression test the option named. For a logic bug, this is the failing test from §2,
  now passing.
- **Verify with the project's own commands**: build, lint and tests, all three. Lint routinely
  catches what a compiler and a passing suite both let through. Report pre-existing failures as
  pre-existing; do not quietly fix or hide them.
- **Re-check the original symptom** by the same route that proved it — a green test suite is not
  evidence that a layout bug is gone.
- Nothing beyond the fix and its test. No commit unless asked; if asked, follow the project's
  commit-message conventions from `git log`.

## Report shape

```
VERDICT: <one of the six> — <one line>

Evidence
  <file:line> → what it does and why that produces the symptom
  <test / screenshot / stacktrace / doc quote>
  Environment assumed: <variant, version, device/browser, locale>
  Not checked:  <what you offered to spend on and the user declined, and which
                 claim that leaves open — omit when nothing was skipped>
  Awaiting:     <an expensive step you have asked about but not yet run, and the claim
                 it would settle. The report ships *with* the question, not after it —
                 omit when nothing is pending>

Context            [omit for the "environment or build" verdict — see §3]
  Regression: <commit + date, or "present since <version>", or "not determined">
  Spread:     <other sites with the same pattern, or "none found">
  Test gap:   <why existing tests missed it, or "no tests cover this area">
  Blast radius: <only when it touches a money/trust path>

Options            [ONLY for a "real bug" verdict — omit the whole block otherwise]
  A. <name> — <one line>
     Where:  <file:line> + patch preview
     Risk:   <contained | needs retest of X | touches shared core>
     Effort: <n files, size>
     Test:   <the test that proves it>
  B. ...
  C. Do not fix — <reason>          [when defensible]

  Recommend: <A/B/C>, because <one sentence>.
```

For a "not a bug" verdict, drop the options block and end with the quoted source of truth, phrased
so the user can paste it back to QC without translating it out of engineer-speak.
