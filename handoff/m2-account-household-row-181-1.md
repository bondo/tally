# Handoff: M2-181.1, PR #1345 (branch m2/account-household-row-181-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Account's Household row (wireframe 18, #785), docs/tasks.toml row M2-181.1. Back from the household screen stays as today.

## Done
- Row, `HouseholdRowViewModel`, strings en+da, icon, tests; self-review findings fixed; task set done; main merged.
- `verify.sh --fast`: all steps passed but `trace`/`trace-tests` (a tag line), fixed in 7e7cfcb8 and rerun alone.

## Next (in order)
1. Record goldens with `scripts/screenshots.sh record`, commit them last. Expected to change: `AccountScreen_*`,
   `AccountScreenTwoStepOn_*` (12), and possibly the dialog goldens drawn over `AccountScreen` (sign-out question,
   unsent sign-out, Your name, Delete account).
2. The pre-push guard refuses them until the orchestrator adds `golden-update`; report blocked.
3. After the review round: push, delete this file.

## Decisions made
- A household read that is refused or failed shows no line, not "None" (only no `householdId` is "None"); a create or
  join still committing is refused (#724). The name then shows when Account is opened again.

## Open findings
- none

## Waiting on the owner
- M2-181.1 row's open Back question
