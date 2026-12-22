# Handoff: M2-169 (branch m2/open-list-type-169)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
An open list shows its type, icon and word, first in the summary line (issue #1300, ITEM-05.7).

## Done
- Tests, acceptance line, wireframes (page and PNGs), task row (done), icons and screen change.

## Next (in order)
1. Record the goldens and commit them last (the draft PR must be open first).
2. The orchestrator runs the review round and adds `golden-update`.

## Screenshot tests and record command
```
scripts/screenshots.sh record
scripts/screenshots.sh verify
```

## Golden files expected
`app/src/test/screenshots/OpenList{Collection,Plain,Empty,ReadOnly,Dropped}_*.png`, and any other golden that draws the
open list's summary line. `OpenListNotOnPhone_*` does not change (no summary line).

## Facts that save time
- Gradle's first dependency download may get HTTP 429; retry.
- `scripts/verify.sh --fast` takes well over 10 minutes in a fresh container.
- A semantics `TextLayoutResult.hasVisualOverflow` is true without real overflow; the test checks lines instead.
