# Handoff: M1-188 process PR (branch m1/approver-all-merges)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Write owner decision 7379631488 (items 2 to 4, on #520) into ORCHESTRATION §1.1 and §7.5, the orchestrator, approver and card prompts,
roles.yaml and the prompt_rules.py pins: the approver approves every owner-only PR merge; the owner keeps settings outside git, network
allowlists, licence and permission acceptances, `.claude` permissions and settings (a PR touching `.claude/`) and the veto.

## Done
- 201fcd7, 51d9926: failing pins and tests first (`_DECISIONS_7379_*`, `_STALE_7379`, narrowed `RETAINED`, card pins; test class
  `Decisions7379631488Tests`; updated DelegatedDecisions, AutonomyDecisions, FollowupsGoldens, 7368 and card restatement tests).
- 295c871: the texts and task row first as M1-186, moved to M1-188 (slot 8) on the orchestrator's id (M1-186 is taken by #532). `prompt_rules.py` ok, `guards.sh` ok, `tasks.py validate` ok.

## Next (in order)
1. Full `python3 -I scripts/test_prompt_rules.py` and `scripts/verify.sh --fast` green; fix what fails.
2. Verifier self-review findings above nit fixed; open the draft PR (template, compatibility note on #531, CI covers the rest).
3. WORKER-RESULT comment on the PR, then send_message to the orchestrator session named in the spawn message.

## Decisions made
- orchestrator.md line 31 drops "approval of the M0.5 design": it is adjacent to the line #531 changes, so whichever PR merges second
  resolves a one-line textual conflict (keep both changes).
- The guards.sh threshold scan keys on removed lines that mention thresholds: each file keeps its `guard thresholds (600/1500)` mention
  (now in the sentence that sends those changes to the approver), and the old exact-change wording stays as stale pins.
- Collaborator texts (D5 design sign-off owner only, Tier 1 "the owner merges", COLLABORATING.md) are left as they are: listed for the owner.

## Open findings
- none yet

## Commands to resume
```
git fetch origin m1/approver-all-merges && git checkout m1/approver-all-merges
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- The full prompt-rules test file takes about 10 minutes; run single classes through unittest's loader for iteration.

## Waiting on the owner
- none
