# Handoff: M1-193.1 retire the merge agent session text (branch process/retire-merge-agent-193-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Owner decision 7412178313 item 1 on #545: no separate merge agent session, the orchestrator merges. Remove the merge agent session's text and pins (rotation, state-body row, tag, 7085221356 check, §8.6 template, roles.yaml `merge-agent`), reword the places for the orchestrator, move the pins to stale lists. Wording only; who may approve or merge what is unchanged. Draft PR 586.

## Done
- f234f46 red tests: `MergeAgentRetiredTests` in `scripts/test_prompt_rules.py` (pinned new phrases, stale sentences, role-row negative cases, card pins).
- Docs reworded: ORCHESTRATION (1.1, 2.1, 3.1, 3.4, 5.4, 7.4, 7.5, 7.6, 7.8; the Merge agent lifetime bullet and the 7085221356 paragraph deleted; §8.6 is now "Retired" so §8.7 keeps its number; the §1 role row `| **Merge agent** |` kept as "the orchestrator's"), `orchestrator.md`, `orchestrator-card.md`, `approver.md`, `agents/roles.yaml` (merge-agent role removed), `docs/PLAN.md`, `REVIEW.md`, `docs/FOLLOW-UPS.md`.
- `scripts/prompt_rules.py`: `_STALE_MERGE_AGENT` (any "merge agent" except the `**Merge agent**` role row and "merge agent session", plus `7085221356`, `role:merge-agent`), new `merge-retired-*` rules, `orch-merge-agent` renamed `orch-merges`, `orch-update-branch` folded into it, token-savings pins for the rotation removed (stale entries added), card pins/stale entries, `_STALE_7412` extended.
- Tests updated: `test_prompt_rules.py`, `scripts/test_merge_ready.py`, `scripts/hooks/test_wiring.py`, `scripts/hooks/test_settings_permissions.py`.
- `docs/tasks.toml`: M1-193.1 status = "done", pr = 586 (revert both if the work is split and this PR is not the last one).
- Local checks green at the last run: `python3 -I scripts/prompt_rules.py`, `scripts/test_prompt_rules.py` (all classes touched), hook tests (903), `scripts/guards.sh`. The full `scripts/verify.sh` run was started; see its result in the PR comment.

## Next (in order)
1. SIZE: the diff is 706 changed lines (adds + dels, base origin/main); the CI guard limit is 600 and ORCHESTRATION §7.1 says split above 500 before the first review round. The orchestrator decides: (a) the `big-pr` label (one concern, coupled pins), or (b) split. A split along independent pins: part 1 = ORCHESTRATION.md + orchestrator.md (shared pin `_DELEGATED` covers both, so they go together); part 2 = card + approver.md + roles.yaml + PLAN + REVIEW + FOLLOW-UPS with their pins and tests (each is an independent DocRule or card pin). Part 2 is about 160 lines, part 1 about 550, so a third part (the new `MergeAgentRetiredTests` class, 114 lines, could move to part 2) may still be needed.
2. After the size decision, run `scripts/verify.sh`, fix what it reports, delete this file in the final commit, push, mark the PR ready only through the orchestrator.

## Decisions made
- "merge request" (the §7.5 term for the merge step) stays; only the merge agent session text went.
- §8.6 kept as a one-line "Retired" heading so §8.7 and later references keep their numbers.
- Scripts SHA-pinned by the PreToolUse guard (`merge_ready.py`, `pretooluse_guard.py`) still say "merge agent" in comments and docstrings; left alone (editing them changes their pins).
- `docs/agent-tuning.md` (history of session costs) left as is.

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin process/retire-merge-agent-193-1 && git checkout process/retire-merge-agent-193-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- `scripts/test_prompt_rules.py` takes about 7.5 minutes in full; run single classes by name (`python3 -I scripts/test_prompt_rules.py MergeAgentRetiredTests Decisions7412178313Tests`).
- The pre-push hook runs the hook tests and takes about 10 minutes; run the push in the background and wait for the remote ref.
- `git fetch origin main:main` first: a stale local `main` makes the pre-push golden guard misfire.
- `scripts/guards.sh` refuses removing a line that mentions "guard thresholds" (the comment in `OrchestratorHandoverAndRecipesTests` stays verbatim).

## Waiting on the owner
- none
