# Handoff: M2-173 / PR #1318 (branch m2/start-list-deletes-173)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The start-time list delete runs again after an offline start (#874). #873 is row M2-173.1, not this PR.

## Done
- #874, test-first, up to 1f18b5c; full `scripts/verify.sh` passed there (124 ok). No code changed since.
- Round 1 reviewed 1f18b5c: R1 changes_requested (comment 7967481441), S1 ready_nits_only (7967490757).

## Next (in order): fix round 1, nothing of it started
1. R1-01: add the emulator test given in comment 7967481441 to `ListResumeEmulatorTest.kt`. It passes on this head; it fails
   when `ListDeleteResume.kt:47` ignores the own query.
2. R1-02: `ListsTest.kt:230` becomes `// trace: M2-173`; `ListResumeEmulatorTest.kt:330` becomes `// trace: M2-173 LIST-04.1`.
3. R1-03: the KDocs of `answered` (`ListsRepository.kt:59`, `ListDeleteResume.kt:24`) also say that a run is not answered when
   the household could not be read.
4. S1-01: M2-173.1's notes in `docs/tasks.toml` say plainly that the row waits for PR #1263. If #1263 is on `main` by then,
   merge `main` and add "M2-147" to its `depends_on` instead.
5. `scripts/verify.sh`, delete this file, push, add round 1 to the PR body's table
   (`python3 -I scripts/round_rows.py --pr 1318 --table`), post the WORKER-RESULT on the PR.

## Open findings
- R1-01 minor, R1-02 minor, R1-03 nit, S1-01 nit: all open.

## Decisions made
- A run repeats at the next home or notice, or when the app comes to the front (as #874 suggests); no connectivity listener.

## Facts that save time
- `verify.sh` took 55 min here and only builds the emulator tests. They ran in a throwaway worktree under Robolectric:
  `src/androidTest/kotlin` added to `:core:data`'s unit tests, `looperMode=INSTRUMENTATION_TEST`, `EmulatorRest.HOST` 127.0.0.1, the unit
  tests' network block off, and `firebase emulators:start --only auth,firestore --project demo-tally` (stop it before `verify.sh`).
- The commit hook takes about 2 minutes, a push with Kotlin changes about 10: run both in the background.
- CI's `ui` job had not finished on 1f18b5c; it must be green before READY.
- The #873 patches are in PR comment 7967312591, against #1263's head 9e52ad9c.

## Commands to resume
```
git fetch origin m2/start-list-deletes-173 && git checkout m2/start-list-deletes-173
scripts/install-hooks.sh
```

## Waiting on the owner
- none
