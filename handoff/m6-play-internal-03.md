# Handoff: M6-03 part A, Play internal workflow (branch m6/play-internal-03)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M6-03 (docs/tasks.toml notes are the spec), split A/B by size (decision 7445973726 on #593). Part A: the build job of
.github/workflows/play-internal.yml, frozen by scripts/check_play_internal.py. Part B: the upload job.

## Done
- 8c8d368 failing tests and wiring; 9621c9b the full A+B implementation (part B's source); the next commit removes part B.
- verify.sh --fast all steps passed on 9621c9b; actionlint and zizmor clean; gitleaks 8.28.0 clean.

## Next (in order)
1. Part A: draft PR, review rounds. Do NOT mark M6-03 done (the tasks.toml note records the split).
2. Part B (later session, same branch name recreated from main after A merges): restore from 9621c9b the upload job and the build
   job's `outputs: upload`, JOBS["upload"] and the id-token-on-upload rule in check_play_internal.py with their tests,
   check_rules_deploy.play_problem with its test; update the README section and mark M6-03 done.

## Decisions made
- No setup-gradle (no cache in a release build; `--no-build-cache`). The AAB artifact is kept one day whenever the build is on.

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin m6/play-internal-03 && git checkout m6/play-internal-03
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- check_rules_deploy.py refuses id-token and the auth action (even the words, in comments too) in every other workflow.
- Count lines with `git diff --numstat origin/main` after `git fetch origin main`.

## Waiting on the owner
- M6-O5 to M6-O10 (setup); nothing blocks the code.
