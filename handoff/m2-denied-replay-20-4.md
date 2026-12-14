# Handoff: M2-20.4 (branch m2/denied-replay-20-4)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-20.4 (docs/tasks.toml): once a denied create's item exists again (its resend or another phone's restore), plan this
client's later ticks and edits of it again on the server state, in order; no "item removed" for them (S1-02, R2-05,
R3-01, R4-01 on #667).

## Done
- Domain: `DeniedCreates` (core/domain list/DeniedCreates.kt) holds the tick/edit denials of an item whose own create
  is denied, gives them back in order (`back`) or drops them (`gone`, then `Quiet`); `CountedWrites.replay` plans them
  change by change. Tests: DeniedCreatesTest (table + oracle property), CountedWritesTest (replay property + R4-01 case).
- Split before review (section 7.1, about 610 counted lines in full): the data wiring and its emulator tests were
  written (d50392a tests, 97344f8 code; verify.sh passed with them) and reverted here; they are task M2-20.4.1
  (docs/tasks.toml), which M2-76 now waits for.

## Next (in order)
1. Draft PR (labels area:sync-merge, risk:high), verifier self-review, WORKER-RESULT on the PR; then review rounds.

## Decisions made
- Only ticks and edits are held (the task's wording); deletes and creates keep M2-20.2's path. A denied tick or edit
  belongs to the last create of its item noted before it (keyed by ChangeRecord numbers).
- A replay is a resend (sends + 1), so a replay denied as Rejected is dropped.

## Open findings
- none yet

## Commands to resume
```
git fetch origin m2/denied-replay-20-4 && git checkout m2/denied-replay-20-4
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The emulator tests run only in CI's `ui` job; locally `:core:data:compileDebugAndroidTestKotlin` checks they compile.
- A first Gradle run can fail resolving the kotlin-dsl plugin (transient); run it again.

## Waiting on the owner
- none
