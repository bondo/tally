# Handoff: M1-216 Play update link (branch m1/play-update-link-216)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The Update screen opens Tally on Google Play (market:// link, https Play URL fallback), not GitHub Releases. See docs/tasks.toml M1-216.

## Done
- Failing tests first (ab9b919), then the implementation: MARKET_URL / PLAY_URL in UpdateScreen.kt, market first, https on IllegalArgumentException, screen stays up if both fail.
- gate_update_note changed in values/ and values-da/; M1-216 status = done in docs/tasks.toml.
- scripts/verify.sh: all green except `guards` (screenshot references changed without the golden-update label) and `screenshots` (5 UpdateScreen goldens changed). Both are the expected golden change.

## Next (in order)
1. Orchestrator adds the golden-update label after the review round.
2. Regenerate the UpdateScreen_* goldens with the golden-update flow and push them.
3. Delete this file in the final commit.

## Decisions made
- Added the two URL constants in the failing-test commit so the test compiles (the pre-commit hook compiles tests) and fails on behavior.

## Open findings
- none

## Commands to resume
```
git fetch origin m1/play-update-link-216 && git checkout m1/play-update-link-216
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- A full scripts/verify.sh takes over 30 minutes here: run it with run_in_background and the 2 h timeout, output to a file.
- Maven Central was rate-limiting (429/404) earlier; it recovered.

## Waiting on the owner
- none
