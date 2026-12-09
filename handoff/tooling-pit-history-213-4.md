# Handoff: M1-213.4 PIT incremental history (branch tooling/pit-history-213-4)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Cache PIT's history from main so a PR that does not touch `core/domain` re-runs few mutants (docs/proposals/check-speed.md item 4; docs/tasks.toml M1-213.4).

## Done
- Nothing implemented. Found that the approved design cannot work with the pinned PIT (below), and stopped before writing tests or code.

## Blocker: PIT 1.30.2 (gradle/libs.versions.toml `pitest`) has no history implementation
- In `pitest-entry-1.30.2.jar` the only `HistoryFactory` is `org.pitest.mutationtest.incremental.ErroringHistoryFactory`. Nothing registers another one in `META-INF/services` (`pitest-entry`, `pitest`, `pitest-command-line`). `SettingsFactory.createHistory` falls back to it when no history plugin is found.
- It throws `PitError`: "History has been enabled but no history plugin has been installed/activated. If you are using https://www.arcmutate.com remember to activate the history plugin with +arcmutate_history".
- Reproduced end to end: with `--historyInputLocation` and `--historyOutputLocation` added to the argument list in `PitestPlugin.kt`, `:fakes:pitest` of the fixture in `scripts/test_pit_task.py` fails with that error at `EntryPoint.pickHistoryStore` (`ErroringHistoryFactory.makeHistory`). The experiment was reverted; the working tree matches main.
- So the notes' design (a cache of the history file plus history arguments in `PitestPlugin.kt`) fails every run it is on. pitest.org's incremental analysis page still lists the two options, but that does not match the 1.30.2 jars.

## Options (owner decision; not taken here)
1. The commercial Arcmutate history plugin: a paid dependency and a licence, outside the owner's approved scope.
2. An own `HistoryFactory` plugin (ServiceLoader): new code well above the "about 30 lines" in the task, with its own risk of a wrong reuse of results in the mutation gate.
3. Another PIT version that has the built-in history: unverified, and a version change is a gate change that the approval (threshold, mutators, targets, timeout unchanged) does not cover.
4. Drop item 4 and keep item 5 (PIT in its own job) and the others for the saving; item 5's own notes say it pays off mainly with item 4.

## Next (in order)
1. Owner picks an option above (or drops M1-213.4). M1-213.5 depends on M1-213.4 in docs/tasks.toml, so the pick also decides whether that dependency stays.
2. If option 2 or 3: a new session, test first as the task notes list (main without history input, PR never writes what main reads, missing or corrupt history falls back to a full run, threshold still 80, the ci.yml cache steps in test_ci_scope.py).

## Decisions made
- Stopped and reported instead of widening scope to a plugin or a PIT upgrade (a gate change needs the owner).

## Open findings
- none

## Commands to resume
```
git fetch origin tooling/pit-history-213-4 && git checkout tooling/pit-history-213-4
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- `python3 -I scripts/test_pit_task.py` runs here (about 35 s for a fixture run once Gradle is warm, about 115 s cold); the PIT jars are then in `~/.gradle/caches/modules-2/files-2.1/org.pitest`.
- ci.yml's unit job allows no step with `if:` or `continue-on-error` other than UNIT_CONDITIONAL_STEPS (scripts/check_debug_apk.py), so the cache step would have needed no `if:`; per-ref cache scoping was the plan.

## Waiting on the owner
- The option above for M1-213.4 (a decision on this PR; no owner task id yet).
