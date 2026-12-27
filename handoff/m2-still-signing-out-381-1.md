# Handoff: M2-381.1 (branch m2/still-signing-out-381-1)

## Goal
Account says that signing out is still going on once it has taken 5 s (docs/tasks.toml, M2-381.1).

## Done
- Code, tests and the M2-381.2 row are on the branch; `origin/main` is merged.
- The six goldens go last, in a commit of their own that changes only those files.

## Next (in order)
1. Record the goldens if the golden commit is not on the remote, commit them alone and push after the label is added.
2. Delete this file in the PR's final commit.

## Decisions made
- The text needs 5 s passed and the clear started: the wait for unsent changes ends in the question at the same 5 s,
  so `SignOut.invoke` reports through `onClearing` when that wait is over (implementer, after self-review).

## Commands to resume
```
git fetch origin m2/still-signing-out-381-1 && git checkout m2/still-signing-out-381-1
scripts/install-hooks.sh
./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true --tests '*.SignOutStillGoingScreenshotTest'
```
Golden files expected, in `app/src/test/screenshots/`: `SignOutStillGoing_{en,da}_{light,dark}.png`,
`SignOutStillGoing_da_light_font200.png`, `SignOutStillGoing_en_dark_font200.png`.

## Facts that save time
- `Number of loaded files in snapshots differs` from KSP: `rm -rf app/build/kspCaches` and run again.
