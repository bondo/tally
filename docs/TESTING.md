# Test strategy

Owner decision 7576740539 (on #733): a test strategy based on ISTQB (CTFL v4.0) and TMap, planned now. This file is the
strategy: what is tested at which level, by which technique, how hard, and when a milestone is done. The rules it builds on
stay where they are: `CLAUDE.md` (test-first, negative cases, no skips), `REVIEW.md` (the checklist), `docs/PLAN.md` sections
4 and 5 (floors and CI gates), `docs/reviews/README.md` (R7, R8, R10). Not adopted: formal IEEE 829 / ISO 29119-3 plan
documents, TMap's full phase model, separate test-management tooling. The rows that build it are M2-66 to M2-80 (section 9).

## 1. Test levels (ISTQB) and where they run

| Level | What it tests here | Where the tests live | `scripts/verify.sh` step | CI job (`ci.yml` and `ci-slow.yml`; `guards` in `guards.yml`) |
|---|---|---|---|---|
| Component | Pure Kotlin domain (Kotest, property tests), view models and screens with fakes (Robolectric), screenshot goldens, the scripts and hooks | `core/*/src/test`, `app/src/test`, `scripts/test_*.py`, `scripts/hooks` | `unit-tests`, `coverage`, `mutation`, `screenshots`, `hook-tests`, the `*-tests` steps | `unit`, `pit`, `screenshots`, `tasks`, `guards`, `selftests` |
| Component integration | Firestore rules against the emulator (allow/deny matrix, fuzzer, mutants); repositories against the Auth and Firestore emulators; `app/` classes against them | `firebase/test`; `core/data/src/androidTest`; the emulator tests of `app/src/androidTest` (section 5) | `firebase-rules` (rules); none for the emulator androidTests (`build` only assembles them) | `firebase`, `firebase-tooling`; `ui` |
| System | The installed app with its real graph on an Android emulator against the emulator suite; the R8 release APK launched | `app/src/androidTest` (flow tests M2-50 to M2-52, M2-36); the `release-smoke` job (M2-54) | none (CI only) | `ui`, `release-smoke` |
| System integration | The real Firebase project and Play: rules deploy and read-back, the internal-track upload | `scripts/rules_readback.py`, `scripts/play_upload.py` (their tests are component level) | the checker steps only | `.github/workflows/rules-deploy.yml`, `.github/workflows/play-internal.yml` |
| Acceptance | The stories' Given/When/Then lines (ATDD), on top of the levels above; the owner's device notes and charters | traced from any level (section 5); R10 issue | `trace` (M2-66) | `tasks` (M2-66) |

`verify.sh` does not run the emulator androidTests; the `ui` job is their only runner (its parts, the job `ui-part`, M2-260), so a PR that adds one reads its result there.
The CI jobs that run the emulators start them on JDK 25, which firebase-tools 16 will require; Gradle stays on JDK 21 (`scripts/check_emulator_jdk.py`,
M2-382). A local run takes the `java` on `PATH`; the Nix shell holds no JDK.

## 2. Test types by quality characteristic (ISO/IEC 25010:2023)

| Characteristic | Tested by | Level |
|---|---|---|
| Functional suitability | acceptance-line tests (section 5); domain property tests (PLAN 4); rules allow/deny | all |
| Performance efficiency | startup measurement (M2-41 to M2-44, M2.md section 6); Firestore reads per action against the free tier (read counter, R8 item 5); Macrobenchmark (M6) | system |
| Compatibility | `minSdk`/`targetSdk` and the Java API level check (`checkJavaApiLevel`); Firebase SDK on the emulator suite | component, system |
| Interaction capability (usability, accessibility) | ATF checks in the `ui` job; goldens light/dark × en/da and Danish 200 %; `HardcodedText`, `MissingTranslation`, plurals per locale; rubric (R9, R12, R10) | component, system, acceptance |
| Reliability | offline and sync: the multi-replica simulation (M2-06), counted writes and races on the emulator (M2-20), the two-client test (M2-36), denied-write handling; resumable deletes | component, integration, system |
| Security | rules allow/deny matrix (REVIEW item 13), the rules fuzzer and mutants (M1-06, M2-17), the counts equal a recount after random runs of item batches (M2-17, #207), random histories of a list keep its log's promises (M3-10), `email_verified` on every rule, gitleaks, zizmor, CodeQL | integration |
| Maintainability | detekt, spotless, Android Lint, Kover floors, PIT floor, ruff, mypy | static, component |
| Flexibility (installability, adaptability) | the release APK installs and starts (M2-54); `LocaleConfig`; screen sizes in charters | system, acceptance |
| Safety | not applicable: the app controls nothing physical | |

## 3. Risk classes (TMap product risk analysis)

Every implementer row gets a product risk class from impact × likelihood. The planner sets it on the row (`risk_class`,
M2-70; until then in the notes as "risk class A"), the reviewer checks it (REVIEW item, M2-72).

| Impact \ Likelihood | Low | Medium | High |
|---|---|---|---|
| **High**: user data lost, corrupted or shown to someone else; a security or privacy hole; a user locked out; a release that does not install or start; cost past the free tier | B | A | A |
| **Medium**: wrong behaviour on a main path that a user notices | C | B | B |
| **Low**: wording, looks, a tooling convenience | C | C | C |

Likelihood is the chance of a defect in the change, not of the situation that triggers it. It is **high** for concurrency,
offline and merge, Firestore rules, auth state, a new library or platform API, or code with no tests yet; **medium** for new
screen or view-model logic and changes to a shared module; **low** for text, config, docs and changes inside one tested pure function.

**Folded in, unchanged:** the protected areas `security-rules`, `sync-merge` and `release` are always class A. Class A is
exactly `risk = "high"` (PLAN 9.1), so effort, reviewers and approvals stay as they are: a first reviewer at max effort in round 1 for
security-rules and sync-merge, a second reviewer in the three protected areas, R7, and the same people approve the same PRs.

| Class | Required levels (measured, section 8; see below) | Techniques (section 4) | Also required (reviewed) | Reviewers |
|---|---|---|---|---|
| A | app code: component **and** integration; rules only: integration; tooling only: component | equivalence partitions and boundary values on every input; decision table or elementary comparison for every rule and permission (an allow and a deny per changed rule); state transitions for every lifecycle; property tests or the fuzzer for invariants; PIT on domain code | a system-level step on the flow tests' harness when the row changes a flow of `docs/product/flow.md` | as today for `risk:high` (above) |
| B | at least one level | partitions and boundary values; state transitions for screen states | integration when the row changes `core/data` or `firebase/`; goldens and screen tests for UI | R1 (Opus) as today |
| C | any level | partitions | | R1 as today; small fix-only rechecks per REVIEW Loop and cap 6 |

A docs-only row, marked `(docs)` at the end of its title as M2-03 and M2-37 are, needs no test in any class and is counted apart.
A row's kind comes from where its tagged tests live: any under `core/` or `app/` makes it an app-code row; only `firebase/test`
a rules row (rules have no component level); only `scripts/` a tooling row, whose integration is its CI job on the PR and on
`main`, which the reviewer checks (a deploy or upload job cannot run on a PR). A row counts as covered through any tag that
names its task id, with or without acceptance lines (section 5).

## 4. Test design techniques and when each applies

| Technique (source) | Applies when | Example here |
|---|---|---|
| Equivalence partitioning (CTFL 4.2.1) | any input or state with groups that behave the same | name valid / blank / too long (M2-04, L1) |
| Boundary value analysis, 2-value; 3-value for class A (CTFL 4.2.2) | any ordered input or limit | name 80/81 code points, years 1900 and current+50, item 2,000/2,001 (L8) |
| Decision table testing (CTFL 4.2.3; TMap DTT) | rules and permissions with several conditions | the rules allow/deny matrix (`firebase/test`, D-2.6) |
| Elementary comparison test (TMap ECT, modified condition/decision) | a Firestore rule with combined conditions, class A | beside the allow case, one deny case per condition of the changed rule in which only that condition fails; the mutant check (`firebase/test/mutants.test.ts`) guards the deny suite itself |
| State transition testing (CTFL 4.2.4) | lifecycles: auth states, membership, two-phase list delete, denied-write classes, sync states | L4 delete phases (M2-11, M2-21); `DeniedWrite` classes (M2-06) |
| Process cycle test (TMap PCT), test depth level 1; level 2 for class A flows | a user flow across screens in `docs/product/flow.md` | the flow tests M2-50 to M2-52 |
| Data cycle test (TMap, CRUD) | an entity that is created, read, updated and deleted by different actors | lists and items across creator and member (M2-18 to M2-21) |
| Data combination test, pairwise (TMap DCoT) | locale × theme × font scale × offline on a screen | the golden set: the 2×2 of en/da × light/dark at 100 % online, Danish light 200 %, plus English dark 200 % (offline on screens with an offline state) and Danish light 100 % offline there (M2-75) |
| Property-based testing | domain invariants over many inputs | PLAN 4 invariants; the sync simulation (M2-06) |
| Mutation testing | checking that domain tests assert | PIT on `core/domain` |
| Checklist-based testing (CTFL 4.4.3) | every review | `REVIEW.md` |
| Error guessing (CTFL 4.4.1) | a bug fix: the failing test first | `escaped` issues (R8 item 3) |
| Exploratory testing with charters (CTFL 4.4.2) | what CI cannot reach: real devices, real mail, Google sign-in, touch, felt speed | section 7 |

**Motion (M2-94.1).** A transition, a sheet or a list reorder is asserted per frame, never with a mid-animation golden: goldens
stay for settled frames. A Robolectric Compose test sets `compose.mainClock.autoAdvance = false` and uses the helper in
`app/src/test/kotlin/dk/bjarkebjarke/tally/framestep/FrameSamples.kt`. `mainClock.stepFrames(max, read, until)` reads a value on every frame until a condition
holds (it fails with the frame count if `max` frames pass first), and the samples are checked with `assertNeverChanges()`,
`assertChangesAtMostOnce()`, `assertMonotone(increasing)` and `assertSettlesWithin(frames)`. The self-tests in `FrameStepTest` show
each assertion failing on the motion it exists to catch. The real soft keyboard exists only on the emulator (M2-94.5).

## 5. Traceability: acceptance line to test

* Each Given/When/Then line of `docs/product/stories.md` sections 1 to 7 gets an id and its milestone in an HTML comment at
  its end, for example `<!-- ac: LIST-02.3 M2 -->` (M2-66). Ids follow the line order once, are then fixed, and a removed id
  is never reused. A story split across milestones (HH-05, HH-06, AUTH-04) gives each line the milestone that builds it; a line that two milestones build takes the earlier one.
* A test names what it covers in a comment on the test or its class: `trace: M2-30.1 LIST-02.1 LIST-02.3` (task id first,
  then line ids; `//` in Kotlin and TypeScript, `#` in Python). A row whose tests assert no acceptance line (tooling, the
  compat suite) tags its task id alone: `trace: M2-78`. The level comes from the file's directory (section 1).
  One exception (M2-216): a file in `app/src/androidTest` that runs against the emulators is at the integration level as well
  as the system level, since no other integration tree can run `app/` classes. It runs against them when its own code
  (comments and strings aside) declares exactly one class and has `@HiltAndroidTest`, `FlowHarnessRule(`, a `@Test` and a call that reads or writes the
  emulators (`AdminReads`, `EmulatorAdminReads`, `AuthEmulator`, or a seed, commit or rules call of `EmulatorRest`). A test on
  fakes, or one that only reaches the emulators (`requireRunning`) or drives them through shared step functions alone, stays
  system only. The marks are read per file; that the tagged test itself asserts against the emulators is reviewed.
* `trace_check.py check` (M2-66, M2-67; in `verify.sh` and the `tasks` job) fails on a line without an id, a duplicate or
  malformed id, a tag naming an unknown line or task, and, for a closed milestone (every row finished) or with
  `--milestone Mx`, on an acceptance line no test names. `trace_check.py report` prints traced, charter-only and untraced lines
  per milestone and the levels per story.
* A line that no automated test can reach (a real mail arriving, a real Google account) is covered by an owner charter
  that names it (section 7) and counts as charter-only, shown apart from traced on the status page.

## 6. Milestone exit criteria and the test completion report

From M1 on (M1-48, M2-39), the R8 worker checks these and puts the report in its milestone comment (`docs/reviews/README.md` 3.2).

| # | Exit criterion | Measured by |
|---|---|---|
| E1 | 100 % of the milestone's acceptance lines traced to an automated test, or to a charter run recorded on the R10 issue | `trace_check.py check --milestone Mx` exits 0 |
| E2 | 100 % of the milestone's done class A and class B rows covered at their required levels (section 3); rows done before M2-71 have no class and are counted apart | the risk-class donut (M2-73, M2-74) |
| E3 | every story of the milestone with a flow in `docs/product/flow.md` has a line traced from a system-level test or a charter run; the PLAN 7 done-when test passes | the system-level donut; the `ui` job |
| E4 | all 15 required checks green on `main` at the milestone's last merge; Kover 95 % line / 90 % branch on `core/domain` and 80 % overall; PIT at or above its floor; no drop against the previous milestone | CI; R8 item 2 |
| E5 | no open blocker or major issue targeting the milestone; every `escaped` issue has a test that fails without its fix | issues; R8 item 3 |
| E6 | from M2 (M1 had no R10): the owner ran the charters picked for the milestone and filed their notes | the R10 issue |
| E7 | from M2: Firestore reads per action within the PLAN 3.3 budget | R8 item 5 |

**Figures (E4, M2-149).** `docs/metrics/coverage.csv` holds the Kover line and branch counts per module and PIT's detected and
total mutants on `core/domain`; the trend is read from it. At each milestone R8 takes new figures on `main`
(a clean checkout, `./gradlew koverXmlReport :core:domain:pitest`, then at once
`python3 -I scripts/coverage_impact.py --figures`; `scripts/test_coverage_impact.py` checks the file) and reports the drop or rise
against the previous milestone's rows. M1 was never measured, so the first baseline is the rows of `main` at `b464d36` (during M2),
which M2's R8 compares with; for `core/data` it compares with 127/1468 lines and 56/983 branches, the baseline without two
test-only files that left `src/main` since (M2-149.2). The new rows go into the file through a PR. `overall` (`:app` and `:core:domain`) carries the
80 % floor. The `core/data` row is in no floor: it counts its JVM tests only, and Kover does not measure the emulator tests
that cover its Firestore and Auth layer.

**`core/data` with the emulator tests (M2-149.1).** The two halves of `:core:data`'s emulator tests (job `ui-part`, M2-260) collect JaCoCo
coverage and hand it to the `ui` job, which merges it with the JVM tests' in one report (`-Ptally.deviceCoverage=true`, plugin `tally.device.coverage`), and
`python3 -I scripts/coverage_impact.py --device` fails the job below the floor in `core/data/coverage-floor.properties`
(whole percent, raise only). The report merges every `*.ec` in the `code_coverage` output of the `:core:data` build,
in any folder, and needs no connected run in its own build: `ui` downloads each half by name into a folder of its own there, so
a missing half fails the job. Its step log prints the row of scope `core/data+emulator`; R8 copies the one of the `main` run it
measures into `docs/metrics/coverage.csv`, beside that commit's four rows. It is counted by JaCoCo, not Kover, so compare it
with earlier `core/data+emulator` rows only. A PR whose `ui` job skips the emulator (`scripts/ci_scope.py`) does not check it.

A criterion not met is a finding. Trace gaps (E1) and coverage gaps (E2) become test-only rows **in the same milestone**,
so its burn-down row, and with it the milestone, waits for them; other findings follow R8's usual target. The report, at most
20 lines, in the R8 comment:

```text
Test completion report, Mx (docs/TESTING.md section 6)
Exit criteria: E1 pass (n/n lines, k charter-only) | E2 ... | E7 ...
Levels: component n test files, integration n, system n; system-level stories n/n
Risk coverage: A n/n, B n/n, C n/n at required level (unclassified done rows: n)
Defects: found in review n (blocker/major/minor), escaped n (by level that should have caught them)
Deviations from docs/TESTING.md and why
Residual risks (what is still untested, by class)
Recommendation: close | close after rows Mx-.. | not ready
```

## 7. Exploratory charters for the owner

Format: *explore* a target *with* resources *to discover* information. 30 to 60 minutes each, on a real phone, notes on the
milestone's R10 issue (M2-O2 for M1 and M2), findings as `feedback` issues as today. No new owner task: the owner picks the
charters for each R10 run, at most three; a charter that names acceptance lines counts for E1 and E3 once run. The Lines
column holds line ids (`trace_check.py` reads it) and only lines no automated test can reach: a real mail, a real Google
account, the share sheet, felt scrolling. A line a test traces counts as traced; a charter with no such line (C5, C8, C9) has an empty cell.

| # | Explore | With | To discover | Lines |
|---|---|---|---|---|
| C1 | sign-up and verification | a new email address, a real inbox, Danish and English | mail delivery, link handling across mail apps, wording | AUTH-05.3, AUTH-06.2, AUTH-06.3, AUTH-08.2, AUTH-08.3 |
| C2 | Google sign-in and the other-method collision | a real Google account and a password account on the same address | the AUTH-10 message and the way back | AUTH-01.3, AUTH-10.3 |
| C3 | invite and join | two phones, the real share sheet, a messaging app | link handling, the join screen, what each phone shows | HH-02.1, HH-03.1 |
| C4 | a shared list in a shop | two phones, airplane mode on and off while both edit | lost or doubled changes, the offline banner, catch-up time | SYNC-01.3 |
| C5 | interruption | killing the app during a list delete, a join and an account deletion | resume after restart, nothing half done | |
| C6 | Danish at 200 % with TalkBack, dark theme | system font size, TalkBack | cut-off text, reading order, missing labels | LANG-01.2, LANG-02.1 |
| C7 | a 300-item collection list | a list filled from a file, a mid-range phone | scrolling, check speed, progress, sorting | ITEM-05.4 |
| C8 | leaving, removal and ownership handover | three accounts in one household | which lists go and stay, what each member sees | |
| C9 | starting and packing a trip (M4-O3) | two phones, a shared trip of about 60 lines, then one started in airplane mode | how long until the other phone shows all of it, missing or doubled lines, both phones ticking at once | |

## 8. Coverage on the status page

`scripts/status_page.py` gets a "Test coverage" section with donut graphs, computed from repository data only (M2-73, M2-74):
**(a)** per milestone, acceptance lines traced / charter-only / untraced; **(b)** per risk class, done rows covered at their
required levels / not; **(c)** system level: the story areas (START, AUTH, HH, LIST, ITEM, VIS, SYNC, LANG) with and without
a system-level test, and the stories traced at system level / only at lower levels / untraced. Static SVG next to
`status.svg`, light and dark, with the same numbers as a table for screen readers.

## 9. Rollout

| Row | What | Env | Class |
|---|---|---|---|
| M2-66 | Trace 1: acceptance-line ids in `docs/product/stories.md`, `trace_check.py` id checks, `verify.sh` and `tasks` job | tooling | B |
| M2-67 | Trace 2: test tags, the untraced-line check, `report` | normal | B |
| M2-68 | Trace 3: tags on the existing START and AUTH tests | normal | C |
| M2-69 | Trace 4: tags on the existing HH, LANG and SYNC-03 tests and the M2 tests so far | normal | C |
| M2-70 | `risk_class` on task rows, validated by `scripts/tasks.py` | normal | B |
| M2-71 | Risk classes on every open implementer row; required from then on | normal | B |
| M2-72 | `REVIEW.md` item, `CLAUDE.md` and the role prompts | tooling, approver | C |
| M2-73 | Coverage model: the donut numbers from repository data | normal | B |
| M2-74 | Donut graphs on the status page | normal | C |
| M2-75 | Pairwise golden set | normal | C |
| M2-76 | Compat 1: the app's Firestore write shapes as a checked-in fixture (section 10) | normal | A |
| M2-77 | Compat 2: every supported fixture against the current rules; the supported floor | normal | A |
| M2-78 | Compat 3: the rules deploy refuses while the live `minVersionCode` is below the floor | tooling, owner merge | A |
| M2-79 | Queued offline writes rejected after a rules change: emulator test and the message | normal | A |
| M2-80 | Read-only lists with a newer `schemaVersion` (owner decision 7578582042) | normal | A |

Until a row lands, what it automates is done by hand: planners write "risk class A/B/C" in the notes now, and the R8
worker counts what the scripts do not yet count. M1-48 waits for M2-66 to M2-69, so M1 closes with the line-level trace.

## 10. Client/server version drift (owner decision 7577984652)

Installed apps lag behind the rules: a rules deploy reaches every install at once, an app update does not. What guards it
today: the `minVersionCode` update gate (START-01, M1-27; it fails open when nothing was ever read), tolerant field-by-field
reads, strict rules (unknown fields denied), and rules landing before the app writes that need them (M2.md section 1).
`schemaVersion` is written on lists and read by nothing yet. Reading older documents is #772's M2-60 and M2-61; this
section is the write side.

**Rollout recipe** (runbook R7 of `docs/milestones/M1.md` points here):

* **Additive** (a new optional field or collection, a wider allow): the rules PR merges and its deploy is approved first,
  then the app PR that writes the new shape. The rules accept the old and the new shape, so every supported fixture still passes.
* **Remove, rename or tighten** (expand, then contract): (1) rules accept the old and the new shape; (2) the app writes only
  the new shape and ships; (3) the owner raises `minVersionCode` in the console to that build's version code, and a PR raises
  the supported floor to the same shape set in the same rollout; (4) wait at least 7 days, and until the owner knows of no
  tester below the floor; (5) the PR that tightens the rules drops the old shape. Its deploy refuses while the live
  `minVersionCode` is below the floor (M2-78; it reads the app config document without a token, which App Check enforcement on Firestore
  (MO-O8) will reject, so M2-78.1 moves the read behind the deploy's own identity before that enforcement). An install that never read the gate can still send the old shape; that write
  is denied and handled as a rejected queued write (M2-79).
* A rules change that fails a supported fixture fails CI from M2-77.3 unless the same PR raises the floor. Raising the floor is a
  breaking change, so it follows steps 3 to 5.

**Backward-compatibility tests:** the write shapes of each shipped shape set (`compat-1` is main's shapes when M2-76 merges)
are checked-in fixtures. From M2-77.3, every fixture at or above the floor runs against the current rules as the right actor (allow) and
as the wrong actors (deny: a non-member, and an unverified token). A fixture holds field types only, so `FORMS` in
`firebase/test/compat.ts` lists other forms the app sends a write in (a `PLAIN` list, an untick, a private list, fewer or more fields, a
name, count or year at its limit), each an allowed row too (M2-150, M2-182); a new form gets an entry there and a narrowed rule that fails it. The floor is
`firebase/test/compat/floor.json` (`shapeSet` and `versionCode`, null until the owner records the first Play build that wrote the shape set, row MO-O21). A floor lower than main's, or a raise of the
shape set that keeps main's version code, is refused by a test that reads main's file (locally; in CI from M2-77.1). The app's current writes must equal the newest fixture, so a shape change without a new fixture fails (M2-76).
The write shapes are built by `core/data/src/main/kotlin/dk/bjarkebjarke/tally/data/shape/Payloads.kt` and listed in
`WriteShapes` (a scan, `InlinePayloadTest`, checks that no payload is built at a call site). A shape change in what it covers makes `:core:data:testDebugUnitTest` fail naming the write and the field; the change then ships a new
fixture, `TALLY_WRITE_FIXTURE=compat-2 ./gradlew :core:data:testDebugUnitTest --rerun` (it writes the next compat-N file in `firebase/test/compat` from the builders), and keeps
`compat-1.json` as it was. The path templates in `WriteShapes` are listed by hand, not read from the call sites. A field name with a dot, such as
`placed.{itemId}`, is a path of an `update()`: only that place changes (M2-270.6). One with a slash, such as `after/name`, is a field
inside a map, which is sent whole (M3-15.3.1); inside `after` the run sends what the item's write of the same batch sends, so a form gives the item's value alone.

**`schemaVersion` policy: read-only** (owner decision 7578582042, from the options in PR #776). An app that meets a list
whose `schemaVersion` is newer than it knows opens it read-only, with "Update the app to edit this list" and a Play link,
and writes nothing in the newer shape; the data layer refuses such a write too. A breaking schema change also raises
`minVersionCode` (the recipe above). M2-80 builds it.

## 11. Planner decisions (cheap to reverse; the plan reviewer checks each)

* **T1 Line ids in `docs/product/stories.md` as HTML comments**, with the milestone. Weighed: ids by position (they shift when
  a line is added), a separate mapping file (it drifts from the text).
* **T2 Trace tags are comments**, task id first, level from the directory. Weighed: JUnit, Kotest and Jest tags or annotations
  (three languages plus Python, and a shared test dependency for an annotation).
* **T3 Where the check fails:** always on malformed or unknown ids; on untraced lines only for a closed milestone or with
  `--milestone`, since most M2 lines are not built yet. A closed milestone cannot lose a trace; R8 makes gaps rows of the
  same milestone (section 6), so nothing closes with a gap. Weighed: failing every PR on its stories (no row-to-line map).
* **T4 M1-48 waits for M2-66 to M2-69** (about four PRs). Weighed: a hand trace at story level, which the back-fill redoes.
* **T5 `risk_class` only on implementer rows, class A exactly `risk = "high"`**, so reviewers and approvals do not change.
  Weighed: separate impact and likelihood fields (more to keep right, no reader needs them).
* **T6 Measured levels are coarse** (A: component and integration for app code, integration for rules, component for tooling;
  B and C: any level); the rest of section 3 is reviewed. Task-only tags let a row with no acceptance line count (R1-04).
* **T7 Donuts in their own SVG next to `status.svg`**, published as `status.md` is, so `.github/workflows/status.yml` keeps
  its steps (M2-74 is a normal-env row). Weighed: inside `status.svg` (it crowds the front picture).
* **T8 Pairwise golden set**: the five goldens per screen today plus English dark 200 %; on screens with an offline state that
  case is offline and Danish light 100 % offline is added. Seven cases cover every pair of the four factors there, six cover
  every pair of the three on the other screens (checked by enumerating the pairs; R1-01).
* **T9 Charters run inside R10**, no new owner task.
* **T10 Ids M2-66 to M2-80**, after M2-49 (TOTP move, #770) and M2-50 to M2-65 (flow tests and device coverage, #772); all rows in M2.
* **T11 The class back-fill (M2-71) covers every open implementer row**, not only M2's, because the field becomes required.
* **V1 The recipe lives here**, with a pointer from runbook R7 (`docs/milestones/M1.md`), so the test rules and the rollout
  steps stay in one place.
* **V2 Fixtures per shape set, not per version code:** a version code comes from the CI run number and is known only after
  merge, and most merges change no write shape. The floor file records the version code that first shipped the floor's shape
  set, which M2-78 compares with the live gate. Weighed: one fixture per release (most would be identical).
* **V3 The 7-day wait** in step 4: the gate is read at each start, and testers are few. The owner can lengthen it per rollout.
* **V4 A rejected queued write shows one short message**, and the app checks the gate again, so a too-old app lands on
  "Update the app" (M2-79). Weighed: a silent drop (the user believes the change was saved). The message wording comes to
  the owner as a new SYNC-02 line in M2-79's PR.

## 12. Calls to outside libraries (M2-398, owner decision 8150265873 on #1704)

Every call to an outside library succeeds at least once in a test with the real library. A fake that accepts everything, and
a test of the refusal only, show nothing about that: two-step verification ended the app at its first real success (#1819).

* **Real library** means the shipped library's code runs through to the call's success, and the test asserts it. What is
  behind it may be an emulator or a faked server (`TotpEnrolSdkTest`). A fake or stub of our port, or of the library's own
  classes, does not count, and neither do the rules tests in `firebase/test`, which do not run our calls.
* **Outside library** means a dependency shipped in the APK that does work for us (Firebase, Google sign-in, ZXing,
  DataStore). The Android platform and the libraries the app is built on (Compose, Hilt, Navigation and the like) are not
  meant.
* **Where no such test is possible** (it needs the real project, Play or a real account), the PR that adds or changes the call
  says so clearly in its description, naming the call, before the owner is asked to try it.
* The calls and their tests are listed in [`docs/OUTSIDE-CALLS.md`](OUTSIDE-CALLS.md), kept up to date by the PRs that change
  either. No check enforces the rule itself; the implementer and reviewer prompts and `REVIEW.md`
  item 17 carry it.
