# Handoff: M2-172 (branch m2/missing-goldens-172)

Delete this file in the PR's final commit.

## Goal
Screenshot goldens #788 still lacks: the sign-out question with and without a known unsent change (wireframes 39, 45).
Screens 27, 28, 44 and 01's message got theirs in M2-140 (#1253), the unfinished-deletion question in M2-133 (#1251).

## Done
- `app/src/test/kotlin/dk/bjarkebjarke/tally/account/SignOutUnsentScreenshotTest.kt`

## Next (in order)
1. `scripts/screenshots.sh record`, commit only the goldens below, last.
2. Push. If the guard refuses (no golden-update label): WORKER-RESULT blocked, message the orchestrator, wait.
3. After the review and label: delete this file in the final commit.

## Golden files expected (app/src/test/screenshots, 12)
`SignOutNotSentYet_` and `SignOutMayNotBeSent_`, each with `en_light`, `en_dark`, `da_light`, `da_dark`,
`da_light_font200`, `en_dark_font200` (`.png`).

## Commands to resume
```
git fetch origin m2/missing-goldens-172 && git checkout m2/missing-goldens-172
scripts/install-hooks.sh
scripts/verify.sh --fast
```
