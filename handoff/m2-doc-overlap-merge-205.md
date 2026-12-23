# Handoff: M2-205 / PR #1376 (branch m2/doc-overlap-merge-205)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
`merge_ready.py` merges without an update when only documents overlap with newer `main` (task M2-205, owner decision 7985666043 on #1088).

## Done
- Rule, docs, task row (done), guard pin; full `scripts/verify.sh` green at 0eb7fe1f (2903 s).
- Self-review findings fixed (the unpacked tree is now a repository of its own; three failing tests first).

## Next (in order)
1. Fix the findings of the review rounds, if any; refresh the review table in the PR body.

## Decisions made
- Documents: `docs/tasks.toml` and `docs/PLAN.md` only (implementer; reasons in the PR body).
- Row is `risk = "normal"`, class B (implementer; M1-241 is `high`, the reviewer may change it).

## Open findings
- none yet

## Commands to resume
```
git fetch origin m2/doc-overlap-merge-205 && git checkout m2/doc-overlap-merge-205
scripts/install-hooks.sh
python3 -I scripts/test_merge_ready.py
```

## Facts that save time
- Any edit of `scripts/merge_ready.py` needs a new `MERGE_READY_SHA256` in `scripts/hooks/pretooluse_guard.py` (`sha256sum`); tooling session only.

## Waiting on the owner
- none
