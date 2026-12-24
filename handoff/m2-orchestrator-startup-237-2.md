# Handoff: M2-237.2 (branch m2/orchestrator-startup-237-2), no PR yet

Delete this file in the PR's final commit.

## State
- Done and pushed: `scripts/handover_check.py start` with tests, the card, ORCHESTRATION 5.2 and the `list_triggers` lines,
  rows M2-237 and M2-237.2 `done`, the M2-237.1 handoff deleted.
- No PR: the branch is above the 500-line split line and above the 600 the CI guard allows without `big-pr`.

## Next
1. The orchestrator decides: `big-pr` (recommended, one command and its pointers) or a split. A split into "state half" and
   "world half plus pointers" costs a second review and approver round, and the first half alone replaces no long read.
2. Open the draft PR with the facts below, delete this file.

## Facts for the PR body
- MT1, same saved data (start-up of orchestrator #218, 2026-12-24): state body 26,052 + comments since the handover 10,554
  + DECISIONS.md 12,917 + wake digest 24,803 = 74,326 characters before (99,129 with the digest printed twice, as #218 did);
  after: the summary, 29,794, plus the few lines of `incoming`. The card grows from 20,415 to 20,958. ORCHESTRATION sections
  are not counted: before and after they can be read by section.
- The first orchestrator that uses both parts of M2-237 reports its context % at the first check-in in its
  `handover-metrics:` line (ORCHESTRATION 5.1).
- Not changed: the ORCHESTRATION 8.1 prompt and `.claude/skills/orchestrator/SKILL.md` still name "body, then comments";
  the card says the summary is that read. Changing them touches `.claude/` (owner merge).
- Full `scripts/verify.sh`: 2956 s, one FAIL (`ruff-format-chunk6-tests`, the new tests). Commits landed during that run.
  On the final code: that step, `test_handover_check.py` and `scripts/lint_python.sh` pass; no full re-run.
- Self-review (verifier): 2 major, 6 minor, 3 nit. Fixed: the two majors, the minors on unreadable comments, cut decisions,
  cut rules and the round-row window, and the nit on `LOCK: not named`. Open: the 8.1 prompt (above), size (above), the
  nits on page length and on repeated PROBLEM lines.
