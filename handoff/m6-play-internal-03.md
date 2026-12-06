# Handoff: M6-03 part A, Play internal workflow (branch m6/play-internal-03)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M6-03 (docs/tasks.toml notes are the spec), split A/B by size (decision 7445973726 on #593). Part A: the build job; part B: upload.

## Done
- 8c8d368 failing tests and wiring; 9621c9b the full A+B implementation (part B's source); e8c4588 removes part B.

## Next (in order)
1. Part A: draft PR, review rounds. Do NOT mark M6-03 done (the tasks.toml note records the split).
2. Part B (same branch name from main after A merges): restore from 9621c9b the upload job, the build job's `outputs: upload`,
   JOBS["upload"] and its id-token rule and tests, check_rules_deploy.play_problem and its test; README; M6-03 done.

## Open findings
- none (no review round yet)

## Facts that save time
- check_rules_deploy.py refuses id-token and the auth action (even the words, in comments too) in every other workflow.
- Count lines with `git diff --numstat $(git merge-base origin/main HEAD)` after `git fetch origin main`.
