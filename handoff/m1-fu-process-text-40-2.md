# Handoff: M1-40.2 split (branch m1/fu-process-text-40-2, PR #1091)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Orchestrator #165 asks to split PR #1091 (505 counted lines; approver refused on size, approve_facts item 3, comment 7860448505; R3 review is clean). Move one self-contained follow-up with its tests and its `docs/tasks.toml` row change to a new branch `m1/fu-process-text-40-3` off `origin/main` with its own draft PR and a new task row (`python3 -I scripts/tasks.py next-id`, check the exact subcommand), leaving #1091 at or under 500 counted lines (aim for 400). No force-push on #1091: move the files out with a normal revert commit.

## Done
- #1091 head bd37e42 (rounds 1 to 3 reviewed; R1-01 to R1-03 fixed; commits 35434ff red, 13bd647 green, 3535c18/6c149d4 round 1, 13aec94/bd37e42 round 2). Pushed and confirmed with `git ls-remote`.
- Nothing of the split is done yet. I stopped because my context is above 30%.

## Next (in order)
1. Pick the item to move. Recommendation: #565 (handoff points / fix-round implementer): CLAUDE.md "Context and handoff" bullets, REVIEW.md item 1, PLAN §6 item 4 / §9.1 table / §9.3, `agents/prompts/implementer.md` (two sentences), `agents/roles.yaml` (two `session:` lines), the pins `_FU402_CLAUDE*` handoff rows, `_FU402_REVIEW`, `_FU402_PLAN` (handoff rows), `_FU402_IMPLEMENTER`, `_FU402_ROLES` in `scripts/prompt_rules.py`, the matching rows in `FuProcessText402Tests` (`scripts/test_prompt_rules.py`), the edits of the old pins (`claude-handoff-and-implementer`, `review-minors-and-cap`, `plan-review-loop`, `plan-handoff`, `impl-kept-across-rounds`, `Pr3RuleTests.test_plan_and_template_follow_the_new_rules`) and `scripts/hooks/test_wiring.py` (`test_claude_md_keeps_one_implementer_per_pr_and_a_fresh_reviewer_per_round`). CLAUDE.md also carries #566 edits (the `PROTECTED` list): move only the #565 hunks. Check with `python3 scripts/pr_size.py` that #1091 lands at or under 500 (aim 400), else move #566 instead or as well.
2. On #1091: one normal commit reverting the moved hunks (test-first not needed for a pure revert, but keep `prompt_rules.py` and the pins consistent: remove the moved pins from the `FuProcessText402Tests` PINNED/STALE rows and from the `_FU402_*` constants, and the moved old-pin edits go back to their old wording). Update the PR body (scope, size, the moved issue) and set no tasks.toml change beyond M1-40.2 `done`; M1-40.2's `notes` should say which issue moved to the new task.
3. New branch off `origin/main`: red commit first (failing pins for the moved item, `FuProcessText402Tests`-style class with its own rule ids, e.g. `fu-40-3-*`), then the text. Add a new `[[task]]` row in `docs/tasks.toml` (id from `tasks.py next-id`, `depends_on` M1-40.2, notes naming the issue, tooling env), status `done` in that PR. Open a draft PR (REST: `gh api repos/bondo/tally/pulls`), template headings from `.github/pull_request_template.md`.
4. Run `scripts/verify.sh` on both branches (the Gradle steps cannot run in this container: `test-results-gate-tests` fails resolving the kotlin-dsl plugin, proxy 403 for repo.gradle.org; say so in the PR body), push plain, confirm with `git ls-remote`, post a WORKER-RESULT on each PR naming the moved files. Message session_013srDQh7y4xNPuAypWQdEeK only if blocked.

## Decisions made
- Split instead of `big-pr`: the orchestrator's instruction (#165).
- Recommendation of #565 as the item to move: its files are mostly different from the others, its pins are separate constants.

## Open findings
- None open on #1091 (R3 clean).

## Commands to resume
```
git fetch origin m1/fu-process-text-40-2 && git checkout m1/fu-process-text-40-2
scripts/install-hooks.sh
python3 scripts/pr_size.py
```

## Facts that save time
- Full prompt-rules tests: `python3 -I scripts/test_prompt_rules.py --jobs 4` (about 6 minutes). Read every shard's result: `grep -E '^(FAIL|ERROR|FAILED)' LOG` and count `^OK` (4 shards), not just the tail.
- `scripts/prompt_rules.py` lines must stay at 160 characters or fewer (`scripts/lint_python.sh`).
- The orchestrator card is capped at 160 lines (`CARD_MAX_LINES`); `docs_check.py` reads a backticked `.tools/` as a missing path, hence the bare `.tools/` in CLAUDE.md and ORCHESTRATION §7.1.
- Old-pin tests mutate the first occurrence of a phrase in `orchestrator.md`; do not repeat a pinned phrase earlier in the file than its original (see the `resetsAt` + 5 minutes case).
- `pr_size.py` before committing counts only commits; run it after committing.
- PR bodies: `gh api -X PATCH repos/bondo/tally/pulls/1091 -F body=@FILE`; body copy in `/tmp/claude-0/s/297226275076/scratchpad/pr_body.md` may be gone, rebuild from the PR.

## Waiting on the owner
- none
