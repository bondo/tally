# Handoff: M2-44 (branch m2/startup-ci-44, PR #1127)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
CI workflow that measures the cold start on a runner emulator (docs/milestones/M2.md section 6, #713).

## Done
- startup.yml, check_startup_workflow.py, its tests, wiring in verify.sh and ci.yml. Rounds 1 and 2 fixed (R1-01, R1-02, R2-01, R2-02); the tests are table-driven.

## Next
1. A fresh review round; the owner merges (tooling, `.github/`). Then the orchestrator dispatches the workflow on main, posts the before figures on #713 and sets M2-44 done (tasks.toml stays `todo` here on purpose).

## Facts that save time
- Full verify.sh takes about 25 to 33 minutes: run it in the background with a long timeout.
- The workflow has not run on a runner; the first dispatch shows netem, the APK path and the base build.
