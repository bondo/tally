# Handoff: M2-270.6.1, PR #1747 (branch m2/choose-my-order-270-6-1)

Delete this file in the PR's final commit.

## Goal
Fix round 2 of PR #1747: choose My order or today's order, also offline (`docs/milestones/M2.md` section 9, K7 to K9, K13).

## Done
- Everything of the task and round 1, up to 2f719f8. Full `scripts/verify.sh` green there. The task row is `done` in `docs/tasks.toml`.

## Next (in order)
1. Failing tests first, in one commit. The emulator test of S2-01 (comment 8122865314) goes in `NewListOpenEmulatorTest` and needs the import `kotlinx.coroutines.flow.first`. The component test of R2-01's patch (comment 8122897339) calls `startIds` with `unsent`, and the pre-commit hook compiles the tests: add the parameter in the same commit, still comparing the merged items with `itemCount`, which is today's fault.
2. The fix: the rest of R2-01's patch (`FirestoreItemOrders.start`, `startIds`). Do not use S2-01's one-liner: it leaves a gap.
3. Full `scripts/verify.sh`, push, then refresh the PR body: round 2 row, test evidence, the new counted size and why it is one concern.
4. WORKER-RESULT on the PR, and one line to the orchestrator, who asked for it.

## Decisions made
- R2-02 (size): the orchestrator adds `big-pr` with its record at the new head.
- Idea, not tried: `(unsent + items).distinctBy { it.id }` instead of `(items + unsent)`. A kept item has this phone's newest name and years, as the screen shows them, so the start would sort by those.

## Open findings
- R2-01, the same fault as S2-01: minor, open, `FirestoreItemOrders.kt:92`. It came with the fix of R1-01.
- R2-02: minor, open, for the orchestrator.

## Facts that save time
- No Android emulator here, and CI's `ui` job skips a draft: the emulator tests have not run in CI. Both reviewers ran theirs on the JVM.
- `verify.sh` takes about 90 minutes, 51 of them `mutation`. Run `./gradlew --stop` first: with an old daemon that step ran out of memory.
- If `:app:kspDebugKotlin` fails with "Number of loaded files in snapshots differs": `ksp.incremental=false` in `~/.gradle/gradle.properties`, and delete `app/build/kspCaches`.
- `InlinePayloadTest`: a write must call its payload builder at the call site, not through a helper.
- CI fails above 600 counted lines. This file counts too until it is deleted.

## Waiting on the owner
- nothing
