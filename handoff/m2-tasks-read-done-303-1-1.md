# Handoff: M2-303.1.1 and M2-303.1.1.1 (branches m2/tasks-read-done-303-1-1, m2/tasks-archive-303-1-1-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Way 1 of M2-303.1: finished rows move to `docs/tasks-done/<milestone>.toml`. Part 1 reads them, its split part adds `tasks.py archive` (rows M2-303.1.1 and .1.1.1).

## Done
- Both branches are pushed and have no PR yet. The reading branch ends at 135287a0 plus this file; the archive branch at 53cc08ff, stacked on it.
- Full `scripts/verify.sh` ran on the archive branch at 41292d6f (both parts): one failure, ruff format of `scripts/test_tasks.py`, fixed in 53cc08ff (ruff format, lint and `test_tasks.py` rerun). The reading branch alone was not run through `verify.sh` after the merge and fixes.
- Both rows are `done` on their branch.

## Next (in order)
1. Wait for #1592 to be squash-merged. Both branches contain its commits (the rows and the size warning).
2. `git merge origin/main` into the reading branch, delete this file, run `scripts/verify.sh`, push, open a draft PR (title `M2-303.1.1: ...`).
3. After that PR merges: merge `origin/main` into the archive branch, run `scripts/verify.sh`, push, open its draft PR.

## Decisions made
- Split: 532 counted lines is above 500 (implementer).
- Stacked on #1592 instead of plain `main`: the trace tags need the rows and the per-file warning needs `size_warnings` (implementer).

## Open findings
- Self-review of both parts: the major (no rows on the branch) and minors on placement, file names and the line count are fixed. Left for M2-303.1.2 (in its row): the real-file tests in `test_tasks.py`, CODEOWNERS for `/docs/tasks-done/`, ORCHESTRATION 4.2 and 4.4.
- Nit left: a comment about a moved row stays in `docs/tasks.toml`.

## Commands to resume
```
git fetch origin m2/tasks-read-done-303-1-1 && git checkout m2/tasks-read-done-303-1-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- A full verify takes about 50 minutes; the mutation step alone about 20.

## Waiting on the owner
- none
