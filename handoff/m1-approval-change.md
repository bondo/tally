# Handoff: M1-243 (branch m1/approval-change)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Implement owner decision 7680868799 (#884): the orchestrator's own low-risk `batch approval:` record is gated by
`scripts/approve_facts.py --low-risk` and is the line it prints; the approver keeps process files, the three areas, risk:high and any PR
the script fails or cannot decide. Task row M1-243 in `docs/tasks.toml` (status done in this PR).

## Done
- Test-first commits: failing tests 867d1ff, implementation 1ae1201, self-review fixes (tests first, then fix), ci_scope input, lint.
- `approve_facts.py --low-risk`: scope (low_risk_path, Kotest content), labels, goldens (label + owner note naming PR, head, round),
  task rows (new ids named by an owner-account round; edits fail), round PASS/FAIL, big-pr label + state record (low-risk only).
- `merge_ready.py low_risk_problems`: a low-risk or orchestrator-session note must be the script's form (owner-relayed form unaffected);
  `MERGE_READY_SHA256` in `scripts/hooks/pretooluse_guard.py` updated.
- Docs: ORCHESTRATION 1.1 (new paragraph after 7412178313) and 7.5, orchestrator.md, the card, approver.md, DECISIONS.md RA4; pins in
  `scripts/prompt_rules.py` (decisions-7680-*), tests `Decisions7680868799Tests` (subclass of the 7412 class, PREFIX attribute).
- Verifier self-review: 3 majors and 6 minors fixed, except 5 (round range coverage, partly: owner-account rounds only) and 9 (done).

## Next (in order)
1. Round 1 (comment 7683221745) fixed in 5441cb5/872f897; round 2 (comment 7684767646) fixed in 3a3d4bf (tests) and caf76cb (fix).
2. Wait for round 3. 566 counted lines without this file (over the ~500 asked; stated in the WORKER-RESULT).

## Decisions made
- Privacy, product and design docs stay non-low-risk (DECISIONS.md RA1). Dependabot bumps keep today's 7412178313 item 2 record
  (orchestrator on #894, until the owner decides); merge_ready accepts that note only for dependency files and action re-pins.
- R1-01: merge_ready re-checks scope, Kotest content and labels at merge (low_risk_scope); the round, deferral, golden and task-row
  facts are not re-derived (that would need approve_facts.py and findings.py pinned in the guard): proposed as a follow-up.

## Open findings
- R1-02..R1-04 fixed; R2-01 fixed (general_content_problems at merge and in --low-risk); R1-01 remainder: golden label fixed,
  round/task-row/golden-note re-derivation at merge left to the proposed follow-up; R2-02, R2-03 fixed

## Commands to resume
```
git fetch origin m1/approval-change && git checkout m1/approval-change
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The full verify.sh takes about 32 minutes; `test-results-gate-tests` can fail on the Gradle kotlin-dsl plugin download (network).
- `python3 -I scripts/test_prompt_rules.py <ClassName>` runs single classes.

## Waiting on the owner
- #884 (the Dependabot question in the PR's WORKER-RESULT)
