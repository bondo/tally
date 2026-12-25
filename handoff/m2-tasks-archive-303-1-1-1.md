# Handoff: M2-303.1.1.1 (branch m2/tasks-archive-303-1-1-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
`scripts/tasks.py archive` moves whole families of finished rows to `docs/tasks-done/<milestone>.toml` (row M2-303.1.1.1; way 1 of M2-303.1). It moves no row itself.

## Done
- Built test-first and pushed, stacked on m2/tasks-read-done-303-1-1 (PR #1613). The row is `done` on this branch.
- The last checks here: `scripts/verify.sh --fast` passed at 9eeeca01. The full run was at 41292d6f (one ruff format error, fixed in 53cc08ff).

## Next (in order)
1. Wait until #1613 is in `main`.
2. `git merge origin/main` with a merge commit (#1613 is squash-merged, so expect conflicts in `scripts/tasks.py`, `scripts/test_tasks.py` and `docs/tasks.toml`).
   Keep this branch's side where `main` only holds #1613's text, and merge `docs/tasks.toml` three ways with the reading branch's head as the base.
3. Delete this file, run `scripts/verify.sh`, push, open a draft PR.

## Decisions made
- Split from M2-303.1.1 for size (implementer; orchestrator #232 agreed).
- Orchestrator #234: a PR that shortens the 206 done notes above 800 bytes comes after both PRs are in, on its own (see row M2-303.1.3, fallback). It needs its own row.

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin m2/tasks-archive-303-1-1-1 && git checkout m2/tasks-archive-303-1-1-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- A full verify takes about 50 minutes; the mutation step alone about 20.
- The guard hook refuses `git checkout --ours` during a merge; resolve the files by editing them.

## Waiting on the owner
- none
