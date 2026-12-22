# Handoff: M2-138 (branch m2/state-issue-by-label-138)

Delete this file in the PR's final commit.

## Goal
M2-138: `scripts/merge_ready.py` finds the state issue by its label and the owner account, not by a pointer PR.
Finding C-04 (comment 7929133630 on #1207), owner decision 7929668571 item 6 on #1088.

## Done
- Task row M2-138 added to `docs/tasks.toml`. No code, test or doc change yet.

## Blocker (the spawn task said: if `.claude/` is needed, stop and report)
- `.claude/skills/orchestrator/SKILL.md` line 11 takes the state issue number from the `STATE_ISSUE = ` line of
  `scripts/merge_ready.py` on `main`. This task removes that line, so `/orchestrator` could not resolve the number.
- Keeping a constant for the skill would leave a number that goes stale at the next rotation.

## Options for the orchestrator or owner
1. Recommended: first a small PR that changes only `SKILL.md`, to look the issue up by label and owner
   (`gh api -X GET repos/bondo/tally/issues -f labels=orchestrator-state -f state=open -f creator=bondo`, stop unless
   exactly one). It does not depend on this task. Keep the string `scripts/merge_ready.py` in the skill:
   `scripts/orchestrator_skill.py` requires it. Then this PR needs no `.claude/` change.
2. Change `SKILL.md` in this PR. The approver does not approve a PR touching `.claude/`, so the owner merges all of it.

## Next (in order, once unblocked)
1. Failing tests in `scripts/test_merge_ready.py`: none open, two open, wrong author, label missing or renamed,
   unreadable answer, truncated answer, a pull request carrying the label.
2. `scripts/merge_ready.py`: replace `STATE_ISSUE`, `PREVIOUS_STATE_ISSUE` and `state_issues()` with a lookup.
   Recheck label, author and state on each returned item; do not rely on the query filters. The approval
   comment's author and unedited checks stay.
3. Move the other readers: `approve_facts.py`, `orch_wake.py`, `spawn_msg.py` (`--state-issue` default),
   `agent_metrics.py` (`_pointer_issue` reads merge_ready.py as text), docstrings in `state_body.py` and
   `orchestrator_skill.py`, the rule near `prompt_rules.py:1108`; their tests, and `test_pipeline_e2e.py`,
   which reads the constants.
4. ORCHESTRATION §3.4, §3.5, §5.4; DECISIONS HO3 (and the "state-rotation pointer PR" mention near line 32).
5. SHA-256 pin in `scripts/hooks/pretooluse_guard.py`; full `scripts/verify.sh`.

## Facts that save time
- Label check on 2026-12-22: exactly one open labelled issue (#1088, owner); the most recently closed is #1012.
  So the new rule accepts today's data.
- The issues list cannot sort by closing time: read every page of closed issues and take the largest `closed_at`,
  refusing if a page cannot be read.
- §5.4 step 2 opens the new issue before closing the old one, so approvals refuse in between. That is the
  intended fail-closed behaviour; say so in §5.4.
- Size is not measured. With this many readers and tests it may pass 500 counted lines; check early and split.
- This session had `TALLY_TASK=tooling`.

## Commands to resume
```
git fetch origin m2/state-issue-by-label-138 && git checkout m2/state-issue-by-label-138
scripts/install-hooks.sh
scripts/verify.sh
```

## Waiting on the owner
- M2-138: the `.claude/` change above (a PR touching `.claude/` is owner-merged).
