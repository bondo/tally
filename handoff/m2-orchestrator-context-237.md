# Handoff: M2-237.1, PR #1475 (branch m2/orchestrator-context-237)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Short worker spawn prompts (`scripts/spawn_msg.py --short`), owner decision 8034374024 on #1430; rows M2-237.* in `docs/tasks.toml`.

## Done
- The feature, pushed at fa9206f3; M2-237.1 is `done` in `docs/tasks.toml`.
- Review round 1 fix (R1-01 to R1-05): test 3b971bec, fix 4ecd5894. Full `scripts/verify.sh` passed on 4ecd5894.

## Next (in order)
1. Round 2 of #1475 reviews the pushed head. Fix what it finds.
2. Before the merge: delete this file, also when round 2 has no findings.

## Decisions made
- The approver has no short form: its full message is shorter than a short prompt (implementer; figures in the PR body).

## Open findings
- R1-01 to R1-05: fixed, not yet re-checked.

## Commands to resume
```
git fetch origin m2/orchestrator-context-237 && git checkout m2/orchestrator-context-237
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Full `verify.sh` takes about 55 minutes on a cold container: run it in the background with a 2 hour limit and a log file.
- `--short` runs the script of `origin/main`, so it cannot be used for real before #1475 is merged. To try it, replace `origin/main` with `HEAD` in the printed command.
- M2-237.2 (start-up summary) belongs to a new session and its own PR.

## Waiting on the owner
- none
