# Handoff: M2-135.3 (branch m2/deletion-exemption-gone-135-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Remove the M2-144 deletion exemption (docs/tasks.toml, row M2-135.3).

## Done
- Failing tests first (55c9273), then the exemption removed from `pr_size.py`, `guards.sh` and `approve_facts.py` (330f832).
- Non-UTF-8 path test kept (7413f33). M2-144.1's note no longer says `guards.sh` pins the names.
- Self-review (Opus verifier): no finding above nit; both nits are fixed.

## Next (in order)
1. Blocked: get the orchestrator's answer on the guard (below).
2. Delete the class `NamedDeletionTests` in `scripts/test_pr_size.py`. All of it tests the removed exemption; it fails until it goes.
3. Set the row's status to `done` and delete this file.

## Decisions made
- The old tests were put back after their removal was committed: `guards.sh` refuses that removal, so the pre-push hook refused the branch.
  No fixture line was rewritten or copied to satisfy the guard (implementer).

## Open findings
- None from review.

## Commands to resume
```
git fetch origin m2/deletion-exemption-gone-135-3 && git checkout m2/deletion-exemption-gone-135-3
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- `guards.sh` reports 13 `removed check setting` lines when the class goes: fixture strings such as `min_threshold = 80` and `fail_under = 90`
  in the tests' temporary repos. No real setting changes. It scans `scripts/test_pr_size.py`, unlike `scripts/hooks/test_guards_sh.py`.
- Two of the 13 lines sit in tests of the removed mechanism only (`test_the_guard_takes_only_...`, `test_a_longer_list_...`).
- A full `scripts/verify.sh` takes about an hour here: run it in the background with the longest timeout.

## Waiting on the owner
- How the guard lets these test lines go (asked in the PR, M2-135.3).
