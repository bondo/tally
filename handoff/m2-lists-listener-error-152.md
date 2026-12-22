# Handoff: M2-152, PR #1272 (branch m2/lists-listener-error-152)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Issue #862: a refused lists read says so with a retry, not "no lists yet". Row M2-152 in `docs/tasks.toml`.

## Done
- Tests first, fix, review follow-ups; full `scripts/verify.sh` passed (2414 s) before the screenshot test was added.
- Screenshot test `ListsUnreadScreenshotTest` (six cases of `GoldenCases.online`).

## Next (in order)
1. Record the goldens with the command below and commit them last. Expected: `app/src/test/screenshots/ListsUnread_`
   `en_light`, `en_dark`, `da_light`, `da_dark`, `da_light_font200`, `en_dark_font200` (`.png`), no other golden changed.
2. The push is refused without the `golden-update` label: report blocked; the orchestrator adds the label.

## Decisions made
- No offline golden: offline the listeners answer from the cache, so the error is not an offline state.
- A failed query with rows from the other query shows the rows and no message (a message there needs a design).

## Open findings
- none

## Commands to resume
```
git fetch origin m2/lists-listener-error-152 && git checkout m2/lists-listener-error-152
scripts/install-hooks.sh
./gradlew -q :app:recordRoborazziDebug --tests '*ListsUnreadScreenshotTest'
```

## Facts that save time
- Full `scripts/verify.sh` takes about 40 minutes here; never start a second run while one is going.

## Waiting on the owner
- none
