# Handoff: M2-156.1.1, PR #1438 (branch m2/late-unshare-156-1-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
A Leave or a Delete household that lost its connection does not undo what the person did meanwhile on another device
(`docs/tasks.toml` M2-156.1.1, `docs/PLAN.md` 3.1). Risk high, class A, `area:sync-merge`: two reviewers per round.

## Done
- Part 1 (#1448, the shared test phone) is on `main`.
- The fix and its tests, up to c80331d1; what each commit does is in the PR body. Full `verify.sh` passed there.
- The merge of `main` after this file's commit: one conflict, two constants added at the same place in
  `FirestoreHouseholds.kt` (`MESSAGE_CHARS` of #1464 and `QUEUED_MS`); both kept.

## Next (in order)
1. Review round 1 starts on the push of that merge. Take its fix round from the findings comments on #1438.
2. Watch the `ui` job, which has not run on this PR (see below).
3. Delete this file in the final commit.

## Decisions made
- The Leave waits up to 5 s for the phone's queued writes and ends `Failed` when they are not all sent (implementer): its
  transactions go past the write queue, and after the Leave the rules deny a change to another's list.
- `threeLists...` in `LateUnshareEmulatorTest` awaits only the deletes that ran: flagged lists are on no page, so none does.

## Open findings
- None from a review yet. Two self-review nits left on purpose, with the reasons in the PR body.

## Commands to resume
```
git fetch origin m2/late-unshare-156-1-1 && git checkout m2/late-unshare-156-1-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- **Size:** about 500 counted lines before this file (`scripts/pr_size.py`); CI fails above 600.
- **Emulator tests without Android:** `verify.sh` only builds them. They run under Robolectric in a throwaway worktree:
  - `core/data/build.gradle.kts`: the `test` source set reads `src/androidTest/kotlin`; add robolectric, the vintage engine,
    `androidx.test` junit and runner, `:core:testing-android`, and the `android-all` jar as `app/build.gradle.kts` does.
  - Set `robolectric.looperMode=INSTRUMENTATION_TEST` (otherwise every Firebase call times out) and `-x checkTestSettings`.
  - Turn off the test network block there: the `jvmArgs` in `Conventions.kt` and the `META-INF/services` of `:core:testing`.
  - `EmulatorRest.HOST` is `127.0.0.1`; put `firestore.rules` in the main assets; one emulator, so one test run at a time.
- 8 tests of `OldShapesEmulatorTest` cannot run that way (HTTP `PATCH` on the desktop JVM). One does a Leave: `ui` job.
- "Number of loaded files in snapshots differs" from `:app:ksp...` is a stale local cache: delete the kspCaches folder in `:app`'s build output.
- `verify.sh` takes about 45 minutes here. Stop other Gradle daemons first, or `mutation` can run out of memory.

## Waiting on the owner
- none
