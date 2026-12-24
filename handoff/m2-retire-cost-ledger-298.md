# Handoff: M2-298 (branch m2/retire-cost-ledger-298)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Retire the empty cost ledger (row M2-298 in `docs/tasks.toml`).

## Done
- Failing tests first, then the removal; row M2-298 set done. Self-review findings fixed.
- One full `scripts/verify.sh`: failed only in tasks-tests, pipeline-e2e-tests, tasks-validate, docs-check-tests and docs-check
  (row in the wrong slot, old review names the removed path). Both fixed; those five re-run green on their own.
- `pacing` on the real repository printed the same figures before and after; `metrics-issue target` answers #1429.

## Next (in order)
1. No PR yet: the change is above 500 counted lines (the CI guard fails above 600). The orchestrator decides `big-pr` or a split.
2. Then open the draft PR, delete this file in its final commit.

## Decisions made
- `agent_metrics.py ledger` (review runs, M1-240) and `unrowed --ledger` (metrics files) stay (implementer).
- `docs/reviews/tooling-review-1.md` is not edited; a scoped entry in `scripts/docs_check_allowlist.txt` names the removed path (implementer).

## Waiting on the owner
- nothing
