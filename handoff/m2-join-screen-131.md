# Handoff: M2-131 (branch m2/join-screen-131)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The join screen follows wireframes 16 and 17 and two Danish wordings match the rest (docs/tasks.toml M2-131; U-07, #784).

## Done
- Tests, then screen, strings and icons; `scripts/verify.sh --fast` green (810 s). Verifier self-review fixed.

## Size: waiting on the orchestrator (no PR opened)
547 counted lines with this file, about 518 without it: above 500, so no PR yet (implementer prompt).
Proposed split: move the export wording and `DanishWordingTest` (about 60 lines, with the 3 AccountScreen goldens) to a
new row; this branch then counts about 460. The other way: one PR at about 518 (the CI guard fails above 600).

## Next (in order)
0. Do what the orchestrator rules on the size, then open the draft PR (`Closes #784`).
1. Record the goldens and commit them last, with `status = "done"` for M2-131 and this file deleted.
2. The push is refused until the orchestrator adds `golden-update` (implementer prompt); never add the label.

## Goldens expected
- `JoinScreen{Open,FailedJoin,Unusable}_*` (18, changed): the screen now follows wireframes 16 and 17.
- `JoinScreen{Already,Offline}_*` (12, new): the two other stop states had no golden.
- `AccountScreen_da_{dark,light,light_font200}` (3, changed): the export row says "ting", not "varer".

## Open findings
- Self-review nits not taken: close icon colour and Join/Not now gap (taste); shared icon bubble composable (separate PR).
- Invite web page still says "deltage": row M2-131.1.

## Commands to resume
```
git fetch origin m2/join-screen-131 && git checkout m2/join-screen-131
scripts/install-hooks.sh
./gradlew -q :app:testDebugUnitTest --tests '*JoinScreenScreenshotTest' --tests '*AccountScreenScreenshotTest' -Proborazzi.test.record=true
```
