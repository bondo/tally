# Handoff: M2-128.4.2.2.1 (branch m2/refused-add-save-128-4-2-2-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Row M2-128.4.2.2.1 of `docs/tasks.toml` as #1590 has it: an item added to a refused new list, or a Save of one of its
items, is kept and sent once the list is there. Closes #1518. Started from 562ffc8d, the reviewed head of #1590.

## Done
- af423f99, 208ac45e: Add and Save plan on what is kept (`PlannedOn.kt`), are held (`ItemCommits.hold`), and `KeptLists`
  is told of every state, change and end.
- 2460318a, 161b3474: R1-04 of #1590 (`GivenBack.sure`), only for a change held here and never sent.
- 19a75b90, 31e09bcb: a change left out of a give-back is told to `KeptLists`, else its list is kept for the session.

## Next (in order)
1. The orchestrator decides the split: the diff counts about 750 lines, above the 500 a PR may have.
2. Once #1590 is in `main`: merge `main` (a merge commit), then open the draft PR; `see #1518` on a line of its own.
3. Set the row to `done` and delete this file in the final commit.

## Decisions made
- "Sent whatever its item was found with" holds only for a change never sent, not for a denied one (implementer): two
  tests of `QueuedWritesRulesEmulatorTest` (#1326, #1327) want a denied tick and untick left out, and still pass.
- A flip that is only numbered is planned once more on the copy as read again: a change held here may have been sent
  just before. No test reaches that moment.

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

## Waiting on the owner
- none
