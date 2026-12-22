# Handoff: M2-131 (branch m2/join-screen-131)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The join screen follows wireframes 16 and 17 and the join screen says "bliv medlem" (export wording split to M2-131.2) (docs/tasks.toml M2-131; U-07, #784).

## Done
- Tests, then screen, strings and icons; `scripts/verify.sh --fast` green (810 s). Verifier self-review fixed.

## Next (in order)
1. The goldens are the last local commit (with this file deleted). Push only when the orchestrator sends the push step,
   after it added `golden-update`. If that commit is gone, record again with the command below.

## Goldens expected
- `JoinScreen{Open,FailedJoin,Unusable}_*` (18, changed): the screen now follows wireframes 16 and 17.
- `JoinScreen{Already,Offline}_*` (12, new): the two other stop states had no golden.

## Open findings
- Self-review nits not taken: close icon colour and Join/Not now gap (taste); shared icon bubble composable (separate PR).
- Invite web page still says "deltage": row M2-131.1.

## Commands to resume
```
git fetch origin m2/join-screen-131 && git checkout m2/join-screen-131
scripts/install-hooks.sh
./gradlew -q :app:testDebugUnitTest --tests '*JoinScreenScreenshotTest' -Proborazzi.test.record=true
```
