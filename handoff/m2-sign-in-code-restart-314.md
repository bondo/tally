# Handoff: M2-314, PR #1617 (branch m2/sign-in-code-restart-314)

Delete this file in the PR's final commit.

## Goal
A-01 and A-06 (four forms) of #1207; row M2-314 in `docs/tasks.toml`.

## Done
- Round 1 reviewed at 8da3939. R1-01: the screenshot cases are pushed (82febe2).

## Next (in order)
1. Goldens for R1-01: record them and commit only them, last (`golden-update` label, added by the orchestrator).

## Open findings
- R1-01, minor, open until the goldens are pushed.

## Commands to resume
```
git fetch origin m2/sign-in-code-restart-314 && git checkout m2/sign-in-code-restart-314
scripts/install-hooks.sh
scripts/screenshots.sh record   # commit only the 12 new files below, then: scripts/screenshots.sh verify
```

## Facts that save time
- Expected goldens in `app/src/test/screenshots`, 6 per name, suffixes `_en_light`, `_en_dark`, `_da_light`,
  `_da_dark`, `_da_light_font200`, `_en_dark_font200`: `SignInMessageCodeStepEnded*` and `EmailSignInCodeStepEnded*`.
- Until they are pushed, CI's screenshot check is red for exactly these 12.
