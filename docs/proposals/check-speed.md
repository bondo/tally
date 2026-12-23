# Where the check time goes, and ranked speed-ups (M1-213)

Analysis only, for the owner (decision 7506927235 on #663). No code, test, threshold, CI or process file is changed here. Each change below
would be its own small tooling PR, after the owner's go-ahead.

Later change: M2-135 deleted the prompt rule checker, so (3) and item 3 below are history.

## Summary

Four things cost most of the time, and none needs a threshold, skip or fuzz-run change. (1) The Gradle gate self-tests and `testLicenseeGate`
run about 90 cold `--no-daemon` builds at 11 to 22 s each; a warm daemon runs the same build in 1.4 s. (2) 61 mutant fuzz tests are 510 s of
the 613 s rules suite and run in one jest process; three processes ran it in 195 s. (3) `test_prompt_rules.py` is one CPU-bound process;
four processes ran it in 161 s instead of 459 s. (4) PIT mutation testing is 415 to 812 s in CI (331 s here), about 95 % of the unit step. Ranked list, with the owner decisions, below.

## Data and method

- **CI:** main run 47973728331 (push, 2026-12-08) and four PR runs: 47992287530 (UI), 47968120132 (rules), 47975019943 (Gradle
  Dependabot, which runs `selftests`), 47974633079 (npm Dependabot). Job and step times from `actions/runs/{id}/jobs`; the job logs hold
  unittest's `Ran N tests in Xs` and jest's per-file lines, but no per-test times for jest or the hook tests.
- **Local:** this container, 4 cores and 15 GB. The repository is public, so a GitHub-hosted runner also has 4 vCPUs; ratios carry over, absolute
  seconds differ (CI vs local: rules tests 571 s vs 613 s, prompt rule tests 425 s vs 459 s).
- **Local runs:** (A) `scripts/verify.sh --fast` with a stale `origin/main` ref, so every scope check said "run": all slow steps ran, as on a
  CI push to main. Its `guards` step failed on the stale ref only (fetching main fixed it); the three slow steps ran beside Gradle, so their
  wall times include contention. (B) `--fast` again after the fetch, as a docs PR sees it. (C) each suite alone, one at a time:
  `pytest --durations` for the prompt rule tests, `jest --json` under `firebase emulators:exec` for the rules tests, a per-test timer for the
  hook tests, `./gradlew --profile` for Gradle. One run of each; CI is noisy (the prompt rule tests took 425 to 760 s on the same code).
- Nothing was installed into the repository. The jest experiment ran in a throwaway copy of `firebase/` outside the repo.

## Where CI time goes

| Job (seconds) | main | UI PR | rules PR | Gradle PR | npm PR | Dominant step (main) |
|---|---|---|---|---|---|---|
| selftests | 1002 | 32 | 36 | 841 | 35 | Gradle gate self-tests 934 |
| firebase | 687 | 625 | 736 | 713 | 644 | rules tests 571 |
| unit | 644 | 1046 | 598 | 610 | 787 | unit tests and coverage 434 (PIT 415 of it; 812, 416, 424, 566 on the other runs), PIT fixture tests 78 |
| tasks | 572 | 929 | 822 | 981 | 778 | prompt rule tests 425 |
| guards | 421 | 506 | 353 | 385 | 435 | hook tests 402 |
| static | 405 | 189 | 118 | 298 | 66 | spotless, detekt, lint 346 |

Run wall time: main 1003 s, PRs 787 to 1046 s, the Gradle PR 1278 s (its jobs started up to 9.4 minutes apart; the `static` job waited 610 s
for a runner while three Dependabot PRs ran at once). The long pole is `selftests` on main, `unit` on the UI and npm PRs, and `tasks` on the
rules PR and the Gradle PR (981 s, ahead of `selftests` 841 s). The scope check skips `selftests` on PRs that change no gate input. Only the
long pole shortens a run; every extra job also adds runner-minutes and, in a burst, queue time.

## Local `verify.sh`

- **Run A (all slow steps, 43 min wall, 86 min of CPU on 4 cores):** the seven Gradle gate self-tests run one after another in the
  foreground, 28 min in all (warnings 756 s, JDK release 217, Java API 147, google-services 152, test settings 155, spotless 45, release
  build 210). Beside them hook tests ran 877 s, prompt rule tests 835 s and firebase rules 904 s. `detekt` 257 s, `lint` 50 s, `build` 84 s.
- **Run B (this branch, 9 min 18 s):** the scope check skipped firebase rules and the gate tests, but hook tests (557 s) and prompt rule
  tests (549 s) ran, because the branch changes `docs/tasks.toml`, an input of both (a change to other `docs/` files alone skips both). A
  docs task that adds a task row therefore pays about 9 minutes under owner decision 7506807547. Every other step is under 70 s.

## Why each suite is slow

### 1. Rules tests (`firebase`, 571 s in CI, 613 s of test time here)

Per file, `fuzz.test.ts` is 538 s of 613 s; everything else is 75 s (`mutants.test.ts` 23 s, `rules.test.ts` 9 s, the rest 2 to 4 s each).
Inside `fuzz.test.ts` (94 tests) the 3000-case model-versus-emulator fuzz is **27 s** (9 ms a case: one admin batch plus one request,
serial). The **61 "the fuzz finds the mutant" tests are 510 s** (median 3.9 s, longest 54 s): each runs the same fuzz until the mutant is caught
(`endOnFailure`), with a cap of 3 x `RUNS` = 9000 cases. So the fuzz run count is not what costs time; the mutant tests are, and they run one
after another in a single jest process (`--runInBand`) against one emulator. That process uses about 1.2 cores (node plus the emulator JVM), so
2 to 3 cores idle. The emulator cannot just be shared by parallel workers as it is: `harness.ts` fixes the project id `demo-tally`, every test
calls `clearFirestore`, and `firebase.json` sets `singleProjectMode: true`.

### 2. Prompt rule tests (`tasks`, 425 s in CI, 459 s here)

One process, one core (user time 457 s of 459 s), no I/O: 366 tests, 5757 subtests, and only 4 `subprocess` calls. Five tests are 254 s
(55 %): `Pr3RuleTests.test_deleting_any_pattern_of_a_doc_rule_fails_that_rule` 94 s, `ResolveThreadSentenceTests` 80 s and 41 s,
`RuleNegativeTests` 27 s, `Pr4RuleTests` 12 s. They call `check_text` or `resolve_permissions` thousands of times over 728 regexes. Profiled,
the 41 s test spends 22 s in `re.search` over 96k calls and 10 s in `resolve_permissions`' own loops. Tried and rejected: the regex cache
(512 entries, fewer than the 728 patterns) is not the cause; raising it to 8192 changed the two heaviest tests from 129 s to 125 s.

### 3. Hook tests (`guards`, 402 s in CI with 8 shards; 331 s with 4 shards here)

Already sharded and CPU-bound: 954 tests, 1069 CPU-seconds (user 850 s, sys 219 s), 80 % of 4 cores busy. Serial per-file times: `test_guards_sh`
213 s (241 tests), `test_gitenv_hostile_config` 230 s (1 test), `test_gitenv_isolation` 222 s (2 tests), `test_guards_cli_flags` 102 s, all
others 5 to 16 s each. The two `gitenv` tests are not slow in themselves: they run **other suites again in child processes** under a
hostile git environment (7 suites, and 3 suites incl. `test_guards_sh`). `test_guards_sh` therefore runs three times, and the two re-runs are
about 430 of the 1069 CPU-seconds (40 %). Inside `test_guards_sh` the cost is `guards.sh` itself: 134 ms a call (68 processes, 37 of them
`git`), about 6 calls a test. The per-test fixture is cheap: `Repo()` (five `git` calls) takes 17 ms.

### 4. Gradle gate self-tests (`selftests`, 934 s on main; the same gates are 28 min locally)

77 tests in seven scripts, each a separate **cold `gradlew --no-daemon`** run (warnings gate 28 tests in 320 s, JDK release 14 in 162 s, and so
on: 11 to 22 s per test). Measured here for one injected init script: a cold daemon-less run 11 to 12 s, the same run on a **warm daemon 1.4 s**
(the init script changes every time, so the configuration cache misses either way; the rest of the 11 s is JVM start and plugin class loading).
`gradle.properties` already turns on parallel, build cache, configuration cache and isolated projects. `scripts/test_release_build_gate.py`
already uses a warm daemon for this reason (its comment: about 25 cold runs took 8 minutes of the static job, PR 607 R1-01); the other six
scripts do not. The same pattern is in `testLicenseeGate` (root `build.gradle.kts`, about 23 nested `--no-daemon` builds): with `--rerun-tasks`,
`detekt` took 275 s, of which `testLicenseeGate` 260 s. That is why `static` on main (346 s) is slow and on PRs (20 to 239 s) is not: `ci_scope`
excludes it unless a gate input changed.

### 5. Gradle unit step (`unit`, 434 s in CI)

Locally `testDebugUnitTest :core:domain:test` takes 97 s (`:app` tests 82 s, `:core:domain` 19 s in parallel; configuration 8 s, JVM start 4 s).
**`koverVerify` depends on `:core:domain:pitest`** (`build.gradle.kts`). PIT's own timing in the five `unit` logs: **415 s on main, 812 s on
the UI PR, 416, 424 and 566 s on the others**, 94.2 to 96.1 % of the "unit tests and coverage" step, for the same 846 mutants (4 threads, 109
`TIMED_OUT`, 108 `NO_COVERAGE`). Alone here it took 331 s. So the unit tests are the small part (about 20 s of that step on main) and PIT
is the step, with a 2x spread between runs. `test_pit_task.py` adds 78 to 106 s of more cold `--no-daemon` runs.
Gradle caches work: setup-gradle restores 10 entries (2.9 GB) in about 50 s, and `static` on a docs PR takes 20 s.

## Proposals, ranked (saving, size, risk, who decides)

Savings are CI wall on the job named, then the effect on the run. Sizes are changed lines, tests included. **Decider:** *none* = an ordinary
tooling-task PR, no process file; *tooling session* = edits a process file (`.github/`, `scripts/hooks/`, ...), which only a
`TALLY_TASK=tooling` session may; *owner* = the project rules or repository settings put it with the owner (thresholds, skips, how a gate
computes its result, branch protection). An item can need both.

1. **Warm Gradle daemon in the six gate scripts, `test_pit_task.py` and `testLicenseeGate`.** Copy the `DAEMON` tuple of
   `test_release_build_gate.py` (`--daemon`, idle timeout 60 s; `--daemon` beats CI's `-Dorg.gradle.daemon=false`). Expected: `selftests`
   934 s to about 250 to 350 s (about 65 runs at 1.5 s, plus 7 first runs at 12 s, plus compile work that remains), `testLicenseeGate`
   260 s to about 50 s, `static` on main 346 s to about 100 s, PIT fixture tests 78 s to about 35 s. Run wall on main 1003 s to about 700 s (then
   `firebase` is the long pole); local gate steps 28 min to about 5 min whenever the scope check says run. Size about 30 lines (tests first:
   a wiring test that no gate script passes `--no-daemon`). Risk: low to medium; builds share JIT and plugin classes, but configuration still
   runs per case, so a cold-only gate bug would be missed, which the release-build test already accepts. Decider: none.
2. **Parallel jest workers for the rules tests.** Measured in a copy outside the repo: three jest processes on one emulator, each with its own
   project id (`demo-tally-0..2`, `singleProjectMode: false`), the 61 mutants split three ways: **195 s against 613 s, all 1224 tests pass**
   (−68 %). In the repository: split the mutant tests into three files fed from one shared list, take the project id from `JEST_WORKER_ID`,
   drop `--runInBand` from `npm test`, set `singleProjectMode: false`, and add a check that the files together run all 61 mutants (as
   `run_hook_tests.py` counts tests). Expected: `rules tests` 571 s to about 200 s, `firebase` job 687 s to about 320 s, local `firebase-rules`
   about 8 min less. Size about 100 lines. Risk: medium (emulator concurrency; separate project ids keep data apart, which the run above
   showed). No fuzz or mutant case is dropped, so it is not a threshold change. Decider: none (`firebase/` is no process file).
3. **Shard `test_prompt_rules.py` over processes, as the hook tests are.** Measured with 4 processes split by test class (a crude split):
   **161 s against 459 s**; splitting the 6-test `ResolveThreadSentenceTests` (115 s alone) by test would give about 120 s. Expected: `tasks`
   job 572 to 981 s down by about 300 s, which shortens the run wherever `tasks` is the long pole (2 of the 5 runs above). Locally it uses idle
   cores only while nothing else runs. Size about 60 lines (reuse `run_hook_tests.py`'s partition and its count check; the CI wiring edits
   `.github/workflows/ci.yml`). Risk: low. Decider: tooling session (for the `ci.yml` wiring); no owner decision.
4. **PIT incremental history** (cache PIT's history file from main, so a PR that does not touch `core/domain` or its tests re-runs few of
   the 846 mutants; main keeps the full run). Not measured. PIT is 415 to 812 s of the `unit` job, so on such PRs the `unit` job would fall
   from 598 to 1046 s to about 200 to 250 s, the biggest single saving on PRs (the UI PR's 812 s PIT run is its largest step). Size about
   30 lines (a cache step in `ci.yml`, history arguments in `PitestPlugin.kt`). Risk: medium (a stale or corrupt history; PIT reuses
   results for unchanged classes and tests). Decider: **owner** (it changes how the mutation gate computes its result; the threshold stays 80)
   and a tooling session (`ci.yml`).
5. **PIT in its own CI job**, beside `unit`. `unit` would drop PIT by running Gradle with `-x :core:domain:pitest` (`koverVerify` depends on
   it, `build.gradle.kts`); the new job runs only `:core:domain:pitest`. Costed from CI: `unit` falls from 644 s to about 230 s on main, and
   the new job needs about 415 s plus setup and the `:core:domain` compile, about 500 s. PIT moves, it is not added: the net extra is the
   second job's setup and compile, about 1 to 2 runner-minutes. The saving on the run holds only after other items: on main today `selftests`
   (1002 s) is the pole, so item 5 alone saves nothing there; after items 1 to 3 it saves about 145 s (644 s to about 500 s). On a run like
   the UI PR (PIT 812 s) the pole is `unit` (1046 s), but `tasks` (929 s) is next, so item 5 alone gives about 120 s, and about 150 s
   (to about 900 s) only after item 3. Worth it mainly with item 4, or on main alone. Size about 40 lines in `ci.yml` plus the
   required-checks list. Risk: medium (a new required check; `test_ci_scope.py` guards "required checks keep reporting"). Decider:
   **owner** (branch protection, `docs/BRANCH-PROTECTION.md`) and a tooling session; no threshold moves.
6. **Fold the two `gitenv` re-runs into one** (hostile config and `GIT_DIR` sentinel in one nested run, `test_guards_sh` runs twice, not
   three times). Saves about 215 of 1069 CPU-seconds, hook tests in CI 402 s to about 330 s. It restructures two isolation tests under
   `scripts/hooks/`. Size about 60 lines. Low value. Risk: low to medium (two isolation tests become one, so a failure names two conditions at once). Decider: tooling session (process file) and **owner** (it merges two test conditions).
7. **Move the Nix check out of the `firebase` job** (44 s) into its own job, and the rest of that job's serial setup (npm install, typecheck,
   lint, format 60 s) while rules tests run: saves up to about 100 s of that job. `ci.yml`, about 30 lines. After item 2 it matters more.
   Risk: low. Decider: tooling session; **owner** too if the new job becomes a required check.
8. **`maxParallelForks` for `:app:testDebugUnitTest`** (82 s of one test JVM). Not measured; an estimate of 30 to 40 s saved after a trial,
   with the Kover agent to be checked. Size about 5 lines (`build-logic`, no process file). Risk: low. Decider: none. Low value.

Combined, costed from the CI numbers above: items 1 to 3 take a main push from about 17 min to about 11 min (`unit`, 644 s, is then the pole)
and leave a PR at 10 to 17 min wherever `unit` is the pole (PIT 415 to 812 s). After items 1 to 3, item 4 takes a PR that does not touch `core/domain` to
about 8 to 11.5 min (`tasks`, 478 to 681 s after item 3, then `guards`, 353 to 506 s, is the pole); after items 1 to 3, item 5 takes a main push to about 8.5 min, and a run like the UI PR only from 1046 s to
about 900 s. Run B above would go from 9 min to about 6 min with item 3 (the hook tests, 331 s alone, then set the floor).

## Not worth doing

- **Template git repo for the hook tests.** `Repo()` costs 17 ms of a test that averages 880 ms. Saving: under 2 %.
- **Porting a tool to another language.** No: none of the slow suites is slow because of Python, TypeScript or Kotlin. They are repeated
  work (three runs of `test_guards_sh`, 61 mutant fuzz loops one after another), serial execution on idle cores and cold JVM starts.
  `guards.sh` (1518 lines of bash, 68 child processes a call) in Python might cost 40 ms a call instead of 134 ms, about 100 s of wall in the
  hook step, for a rewrite of a process file with 320 tests that guard it. The regex rules in `prompt_rules.py` are the same work in any
  language, and the rules tests wait for the emulator, not for node. A port is more risk than the saving.
- **Regex precompilation or a bigger `re` cache** for the prompt rules: measured, 3 %.
- **Fewer fuzz or mutant runs on PRs** (for instance, mutants only on main): about 510 s of the rules step. It would be a threshold change
  under CLAUDE.md, and items 2 and 3 get most of that saving without it. Not proposed; if the owner wants it, say so.

## Limits of this analysis

One local run of each suite; the CI run-to-run noise above is 15 to 70 % on the Python suites, and PIT varied 2x (415 to 812 s) across five runs, so the PIT items carry a wide range. Local Gradle times start from a populated
local cache and need not match CI's restored cache. The jest experiment used three processes on four cores; the real change should be measured
in CI. The 96 s of `test-results-gate-tests` in run A, and `maxParallelForks`, were not examined.
