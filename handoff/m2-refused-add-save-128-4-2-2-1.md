# Handoff: M2-128.4.2.2.1 (branch m2/refused-add-save-128-4-2-2-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Row M2-128.4.2.2.1 of `docs/tasks.toml`: `KeptLists` is told of every state, change and end. Started from 562ffc8d, the
reviewed head of #1590. The row was split in three when it was written (orchestrator #235): .1, .5 and .6.

## Done
- .1: the tree of 2f9ef5b9, about 150 counted lines; the head of this branch, with the rows of all three.
- .5, an add and a Save on a refused list (#1518): `git diff 2f9ef5b9 3acf58c8 -- core`, 411 lines.
- .6, an untick over a held tick, and R1-04 of #1590: `git diff 3acf58c8 9ac3d4ff -- core`, 329 lines.
  Each of the three trees was tested on its own. .5 and .6 are on this branch only, taken off its head again: the
  implementer may push to no other branch, so nobody made the two asked for (the same name with -b and -c at the end).
- The commits before 2f9ef5b9 show the test-first order of all three. Self-review: 1 major, 2 minor, 2 nits, all fixed.

## Next (in order)
1. Wait till #1590 and the property test M2-128.4.2.2.4 are in `main`; no PR before that.
2. Merge `main` (a merge commit), run the full `scripts/verify.sh`, open the draft PR of .1.
3. Set the row to `done` and delete this file in the final commit.
4. .5 and .6 the same way, each from `main` once the one before is merged: apply its diff above.

## Decisions made (implementer)
- .6: "sent whatever its item was found with" holds only for a change never sent, not for a denied one: two tests of
  `QueuedWritesRulesEmulatorTest` (#1326, #1327) want a denied tick and untick left out, and still pass.
- .6: a flip the copy has already is held too when something holds (the row said only numbered), so that its entry takes
  the place of the held tick's in the session's record; else the next start would tell of that tick as lost.
- .6: known limit, to say in its PR: the have count on the home can show as -1 while the add of the item is queued.

## Open findings
- none yet: no review round

## Commands to resume
```
git fetch origin m2/refused-add-save-128-4-2-2-1 && git checkout m2/refused-add-save-128-4-2-2-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- No KVM in the container, so no Android emulator. The emulator tests of `core/data` were run on the JVM instead: a
  throwaway worktree with `core/data/src/androidTest` as a test source set under Robolectric (`looperMode` set to
  `INSTRUMENTATION_TEST`), `EmulatorRest.HOST` as 127.0.0.1, and `firebase emulators:start --only auth,firestore`. Two
  tests cannot pass there, before this change either: `aFailedRoundCanReadTheSdksConnectionLines` (logcat) and
  `aCheckThatIsNeverAnsweredOnACopyOfTheKnownVersionGivesBack` (a clock that stands still).
- `kspDebugKotlin` that fails with "Number of loaded files in snapshots differs": delete the build folder of `app`.
- Full `scripts/verify.sh` takes 40 minutes; with other builds running its mutation step dies for lack of memory.

## Waiting on the owner
- none
