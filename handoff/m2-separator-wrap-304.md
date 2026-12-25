# Handoff: M2-304 / PR #1598 (branch m2/separator-wrap-304)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
A Lists row's dot wraps with the part after it at 200 % font (#769, task M2-304 in docs/tasks.toml).

## Done
- Failing test eb3d2cd, fix 2be6398, preview 8d634ad. Unit tests and `verify.sh --fast` pass. Draft PR #1598.

## Next (in order)
1. Record the goldens, commit them last as one commit of golden files only. Do not push it.
2. Push it only when the orchestrator says the PR has `golden-update`.

## Commands to resume
```
git fetch origin m2/separator-wrap-304 && git checkout m2/separator-wrap-304
scripts/install-hooks.sh
./gradlew :app:recordRoborazziDebug
git status --short app/src/test/screenshots
```
Golden files expected to change (12, all `app/src/test/screenshots/`): ListsReadOnly_* (all six: the read-only line
wraps at 100 % too), and ListsScreen_da_light_font200, ListsScreen_en_dark_font200_offline, ListsFiltered_da_light_font200,
ListsFiltered_en_dark_font200, ListsPinned_da_light_font200, ListsPinned_en_dark_font200.

## Facts that save time
- The new branch tracked origin/main: always `git push -u origin m2/separator-wrap-304`.
- KSP "Number of loaded files in snapshots differs": `ksp.incremental=false` in `~/.gradle/gradle.properties`, `./gradlew --stop`.

## Waiting on the owner
- none
