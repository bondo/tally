# Handoff: M2-44 (branch m2/startup-ci-44, PR #1127)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
CI workflow that measures the cold start on a runner emulator and uploads the figures (docs/milestones/M2.md section 6, #713).

## Done
- startup.yml, check_startup_workflow.py and its tests, wired into verify.sh and ci.yml (commits 87566e3, 2f0f409).
- Round 1 fix: R1-01 (concurrency moved from the workflow into the job) and R1-02 (top-level keys, env and the job's concurrency frozen); failing-test commit first.

## Next (in order)
1. Fresh review round on the push; the owner merges (tooling, `.github/`).
2. After the merge the orchestrator dispatches the workflow on main and posts the before figures on #713, then sets M2-44 done (docs/tasks.toml stays `todo` in this PR on purpose).

## Decisions made
- docs/tasks.toml M2-44 stays `todo`: the row says the orchestrator sets it done after the dispatch run.
- No traces in the artifact: startup_measure.py writes none.

## Open findings
- R1-01 major: fixed. R1-02 minor: fixed.

## Commands to resume
```
git fetch origin m2/startup-ci-44 && git checkout m2/startup-ci-44
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Full verify.sh takes about 33 minutes: run it in the background with a long timeout.
- The workflow has not run on a runner; the first dispatch shows netem, the APK path and the base build.

## Waiting on the owner
- Merge of PR #1127.
