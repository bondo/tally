# Handoff: M2-381 (branch m2/hanging-connect-sign-out-381)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-381 in `docs/tasks.toml`: can the app end the sign-out wait sooner when a connect hangs? Draft PR #1707.

## Done
- Part 1: nothing found within the limits, so no part 2. Result in the row and the PR body; rows M2-381 (done) and M2-381.1 (97fed209). Self-review fixed before the commit.

## Next (in order)
1. Add the owner row for the yes to M2-381.1's text, with the `MO-O` id the orchestrator gives (asked for): title "Approve the text that says signing out is still going on (M2-381.1)", assignee owner, `depends_on = ["M2-381"]`, below its slot line; add it to M2-381.1's `depends_on`.
2. Delete this file in the same commit.

## Commands to resume
```
git fetch origin m2/hanging-connect-sign-out-381 && git checkout m2/hanging-connect-sign-out-381
scripts/install-hooks.sh
python3 -I scripts/tasks.py validate
```

## Waiting on the owner
- the owner row above (id from the orchestrator)
